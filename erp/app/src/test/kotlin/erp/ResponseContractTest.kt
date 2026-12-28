package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.harness.RepoFiles
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ResponseContractTest @Autowired constructor(
    private val mvc: MockMvc,
    private val db: JdbcTemplate,
    private val json: ObjectMapper,
    private val catalog: CatalogService,
) {
    private val contract = json.readTree(RepoFiles.doc("openapi.json"))
    private val stockPath = "/api/units/{plant}/stock/materials/{materialId}"
    private val dashboardPath = "/api/units/{plant}/dashboard"
    private val managementPath = "$dashboardPath/management/{metric}"

    /** MariaDB validates expanded schemas. Its numeric type with multipleOf=1 represents an OpenAPI integer. */
    private fun validationSchema(node: JsonNode): Any {
        if (node.isArray) return node.values().map(::validationSchema)
        if (!node.isObject) return node
        node["\$ref"]?.let { ref ->
            val path = ref.stringValue()
            require(path.startsWith("#/"))
            val target = contract.at(path.drop(1))
            require(!target.isMissingNode) { "Missing contract reference: $path" }
            return validationSchema(target)
        }
        val fields = node.properties()
            .filterNot { it.key == "nullable" || it.key == "example" }
            .associateTo(mutableMapOf()) { (key, value) -> key to validationSchema(value) }
        if (node["type"]?.stringValue() == "integer") {
            fields["type"] = "number"
            fields.putIfAbsent("multipleOf", 1)
        }
        if (node["nullable"]?.booleanValue() == true) {
            return mapOf("anyOf" to listOf(fields, mapOf("type" to "null")))
        }
        return fields
    }

    private fun response(template: String, method: String, status: Int, actual: MockHttpServletResponse): JsonNode {
        val context = "$method $template ($status)"
        assertEquals(status, actual.status, "$context: ${actual.contentAsString}")
        val definition = contract["paths"][template][method]["responses"].path(status.toString())
        assertTrue(definition.isObject, "Undocumented response: $context")
        val body = actual.contentAsString
        if (!definition.has("content")) {
            assertTrue(body.isEmpty(), "$context: unexpected body: $body")
            return json.readTree("null")
        }
        val mediaType = MediaType.parseMediaType(requireNotNull(actual.contentType))
        val schema = definition["content"]["${mediaType.type}/${mediaType.subtype}"]["schema"]
        val expanded = json.writeValueAsString(validationSchema(schema))
        val valid = db.queryForObject("select json_schema_valid(?,?)", Int::class.java, expanded, body)
        assertEquals(1, valid, "$context: $body does not match $expanded")
        return json.readTree(body)
    }

    private fun principal(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(System.getenv("OIDC_ISSUER")) }

    @Test fun inventoryTabsAndItemPhotosMatchTheirResponseSchemas() {
        val code = UUID.randomUUID().toString()
        val group = GroupId("mundo-eduk")
        val category = catalog.save(group, Kind.CATEGORY, ItemInput(code, "Madeira"), null)
        val unit = catalog.save(group, Kind.UNIT, ItemInput(code, "Placa", "contagem"), null)
        val material = catalog.save(
            group,
            Kind.MATERIAL,
            ItemInput(code, "Placa branca", categoryId = category.id, unitId = unit.id, isIntermediateProduct = true),
            null,
        )
        val product = catalog.save(group, Kind.PRODUCT, ItemInput(code, "Quadro"), null)
        val actor = principal(UUID.fromString("00000000-0000-4000-8000-000000000002"))
        for (route in listOf(
            "stock/materials",
            "stock/products",
            "stock/products/{productId}",
            "stock/items/{id}/photo",
            "catalog/{kind}/{id}/photo",
        )) {
            val template = "/api/units/{plant}/$route"
            val url = template.replace("{plant}", "eduk").replace("{kind}", "material")
                .replace("{productId}", product.id.toString()).replace("{id}", material.id.toString())
            response(template, "get", 200, mvc.get(url) { with(actor) }.andReturn().response)
        }
    }

    @Test fun stockSuccessAndValidationErrorMatchResponseSchemas() {
        val code = UUID.randomUUID().toString()
        val category = catalog.save(GroupId("mundo-eduk"), Kind.CATEGORY, ItemInput(code, "Madeira"), null).id
        val unit = catalog.save(GroupId("mundo-eduk"), Kind.UNIT, ItemInput(code, "Placa", "contagem"), null).id
        val material = catalog.save(
            GroupId("mundo-eduk"),
            Kind.MATERIAL,
            ItemInput(code, "Placa de teste", categoryId = category, unitId = unit),
            null,
        ).id
        val actor = principal(UUID.fromString("00000000-0000-4000-8000-000000000002"))
        val balance = "/api/units/eduk/stock/materials/$material"
        val opening = "$balance/opening/${UUID.randomUUID()}"
        fun open(quantity: String) = mvc.put(opening) {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("quantity" to quantity, "unitId" to unit))
        }.andReturn().response

        val putPath = "$stockPath/opening/{requestId}"
        response(putPath, "put", 200, open("12.75"))
        val statement = response(stockPath, "get", 200, mvc.get(balance) { with(actor) }.andReturn().response)
        assertEquals("12.75", statement["physical"].stringValue())
        assertEquals("opening", statement["movements"].single()["kind"].stringValue())
        val error = response(putPath, "put", 400, open("0"))
        assertTrue(error["error"].stringValue().isNotBlank())
        response(stockPath, "get", 401, mvc.get(balance).andReturn().response)
    }

    @Test fun dashboardResponsesRespectSchemasRolesAndPlantScope() {
        val group = "grupo-demo"
        val plants = List(2) { "contract-${UUID.randomUUID()}" }
        val operator = UUID.randomUUID()
        val manager = UUID.randomUUID()
        val product = catalog.save(GroupId(group), Kind.PRODUCT, ItemInput(UUID.randomUUID().toString(), "Kit teste"), null).id
        for (plant in plants) db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        for ((person, role) in listOf(operator to "operator", manager to "manager")) {
            db.update(
                "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
                person,
                group,
                System.getenv("OIDC_ISSUER"),
                person.toString(),
                role,
            )
            for (plant in plants) {
                db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, person, role, plant)
                for (action in listOf("dashboard.read", "sales.read")) {
                    db.update("insert into operational_grant values(?,?,?,?,true)", group, plant, person, action)
                }
            }
        }
        val home = plants.first()
        db.update("insert into operational_grant values(?,?,?,?,true)", group, home, manager, "dashboard.management")
        fun shipped(plant: String, quantity: Int): UUID {
            val sale = UUID.randomUUID()
            db.update("insert into finished_stock(plant_id,product_id,opening,sold) values(?,?,?,?)", plant, product, quantity, quantity)
            db.update(
                """insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_subject,actor_issuer,shipped)
                values(?,?,?,'2026-11-28','Loja',?,40,?,?,?)""",
                plant,
                sale,
                product,
                quantity,
                operator.toString(),
                System.getenv("OIDC_ISSUER"),
                quantity,
            )
            db.update(
                """insert into sale_dispatch(plant_id,sale_id,id,event_date,quantity,actor_subject,actor_issuer)
                values(?,?,?,'2026-11-28',?,?,?)""",
                plant,
                sale,
                UUID.randomUUID(),
                quantity,
                operator.toString(),
                System.getenv("OIDC_ISSUER"),
            )
            return sale
        }
        val homeSale = shipped(home, 10)
        val otherSale = shipped(plants.last(), 2)
        fun read(plant: String, actor: UUID, template: String, status: Int): JsonNode {
            val path = template.replace("{plant}", plant).replace("{metric}", "sales")
            val result = mvc.get(path) {
                with(principal(actor))
                param("from", "2026-11-28")
                param("until", "2026-11-28")
            }.andReturn().response
            return response(template, "get", status, result)
        }
        for ((plant, sale) in plants.zip(listOf(homeSale, otherSale))) {
            val event = read(plant, operator, dashboardPath, 200).single()
            assertEquals(sale.toString(), event["sourceId"].stringValue())
            assertTrue(
                event.propertyNames().all {
                    it in setOf("kind", "sourceId", "recordId", "orderId", "label", "date", "quantity", "unit")
                },
                "Operational event exposes additional information: $event",
            )
            read(plant, operator, managementPath, 403)
        }
        val period = read(home, manager, managementPath, 200)
        assertEquals("400.00", period["total"].stringValue())
        assertEquals(homeSale.toString(), period["entries"].single()["sourceId"].stringValue())
        read(plants.last(), manager, managementPath, 403)
        db.update("delete from operational_grant where plant_id=? and account_id=? and action='sales.read'", home, manager)
        read(home, manager, managementPath, 403)
    }
}
