package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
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
class StockCategoriesTest @Autowired constructor(
    private val mvc: MockMvc,
    private val db: JdbcTemplate,
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val json: ObjectMapper,
) {
    private val group = GroupId("mundo-eduk")
    private val actor = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private fun read(path: String, status: Int = 200, plant: String = "eduk"): JsonNode {
        val response = mvc.get("/api/units/$plant/stock/$path") { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun item(kind: Kind, name: String, unit: UUID? = null, category: UUID? = null) = catalog.save(
        group,
        kind,
        ItemInput(
            UUID.randomUUID().toString(),
            name,
            dimension = if (kind == Kind.UNIT) "contagem" else "",
            unitId = unit,
            categoryId = category,
        ),
        null,
    )

    @Test fun distinguishesAnIntermediateFromItsParentsAcrossPublications() {
        val category = item(Kind.CATEGORY, "Madeira").id
        val unit = item(Kind.UNIT, "Placa").id
        val raw = item(Kind.MATERIAL, "Placa crua", unit, category).id
        val plate = item(Kind.MATERIAL, "Placa 2,5 mm branca UF", unit, category).id
        val part = item(Kind.PART, "Base").id
        val prepainted = item(Kind.MATERIAL, "Placa já pintada", unit, category).id
        db.update("update item set is_intermediate_product=true where id=?", prepainted)
        val coating = item(Kind.PRODUCT, "Pintura da placa").id
        val board = item(Kind.PRODUCT, "Quadro de rotina")
        val alphabet = item(Kind.PRODUCT, "Prancha do alfabeto")
        val blankSheet = Sheet(listOf(PieceLine(part, 1, listOf(RouteStep("corte")))), emptyList())
        val plateLine = MaterialLine(plate, unit, 1.toBigDecimal())
        fun publish(product: UUID, sheet: Sheet) {
            val draft = sheets.create(group, product, sheet)
            sheets.publishIn(db, "eduk", group, product, draft, draft.revision, Actor("teste", "engenharia"))
        }
        fun material(id: UUID) = read("materials").single { it["id"].stringValue() == id.toString() }
        fun usedIn(id: UUID) = material(id)["usedIn"].values().map { it["id"].stringValue() }.toSet()
        val rawLine = MaterialLine(raw, unit, 1.toBigDecimal())
        val coatingSheet = blankSheet.copy(materials = listOf(rawLine), output = StockOutput(plate, unit))
        sheets.create(group, coating, coatingSheet)
        assertEquals("intermediateProduct", material(prepainted)["category"].stringValue())
        assertTrue(material(prepainted)["usedIn"].isEmpty)
        assertEquals("raw", material(plate)["category"].stringValue())
        publish(coating, coatingSheet)
        publish(board.id, blankSheet.copy(materials = listOf(plateLine)))
        publish(alphabet.id, blankSheet.copy(materials = listOf(plateLine)))
        val intermediateProduct = material(plate)
        assertEquals("intermediateProduct", intermediateProduct["category"].stringValue())
        val inputMaterial = material(raw)
        assertEquals("raw", inputMaterial["category"].stringValue())
        val rawUses = inputMaterial["usedIn"].values().map { it["id"].stringValue() to it["kind"].stringValue() }
        assertEquals(listOf(coating.toString() to "product"), rawUses)
        assertEquals(plate.toString(), read("products/${board.id}")["intermediateProducts"].single()["id"].stringValue())
        assertEquals(
            listOf(board, alphabet).sortedBy { it.value.code }.map { it.id.toString() },
            intermediateProduct["usedIn"].values().map { it["id"].stringValue() },
        )
        assertTrue(
            intermediateProduct["usedIn"].any {
                it["code"].stringValue() == board.value.code && it["name"].stringValue() == board.value.name
            },
        )
        assertTrue(read("products").none { it["id"].stringValue() == coating.toString() })
        val alternative = item(Kind.PRODUCT, "Pintura alternativa").id
        publish(alternative, coatingSheet)
        assertEquals(setOf(coating.toString(), alternative.toString()), usedIn(raw))
        publish(alternative, coatingSheet.copy(output = StockOutput(prepainted, unit)))
        assertEquals(setOf(coating.toString(), alternative.toString()), usedIn(raw))
        publish(alternative, blankSheet)
        read("products/$coating", 404)
        db.update("insert into finished_stock(plant_id,product_id,opening) values('eduk',?,2)", coating)
        assertEquals(2L, read("products/$coating")["physical"].longValue())
        publish(board.id, blankSheet.copy(materials = listOf(rawLine, MaterialLine(prepainted, unit, 1.toBigDecimal()))))
        publish(coating, blankSheet)
        assertEquals(setOf(board.id.toString()), usedIn(raw))
        assertEquals(prepainted.toString(), read("products/${board.id}")["intermediateProducts"].single()["id"].stringValue())
        assertEquals("intermediateProduct", material(plate)["category"].stringValue())
        assertEquals(setOf(alphabet.id.toString()), usedIn(plate))
        catalog.edit(group, Kind.PRODUCT, alphabet.value.copy(active = false), alphabet.id)
        assertTrue(material(plate)["usedIn"].isEmpty)
    }

    @Test fun usesFinishedAccountsInTheSelectedPlantAndPreservesInactiveStock() {
        val product = item(Kind.PRODUCT, "Kit acabado")
        val route = "products/${product.id}"
        assertTrue(read("products").any { it["id"].stringValue() == product.id.toString() })
        assertEquals(0L, read(route)["available"].longValue())
        db.update(
            """insert into finished_stock(plant_id,product_id,opening,produced,sold,disputed,sale_reserved)
            values('eduk',?,10,4,3,1,2)""",
            product.id,
        )
        catalog.edit(group, Kind.PRODUCT, product.value.copy(active = false), product.id)
        val historical = read("products").single { it["id"].stringValue() == product.id.toString() }
        assertEquals(product.value.name, historical["name"].stringValue())
        val balance = read(route)
        assertEquals(listOf(11L, 2L, 8L), listOf("physical", "reserved", "available").map { balance[it].longValue() })
        // Auditoria de UI: a lista já traz o mesmo saldo da tela do produto.
        assertEquals(listOf(11L, 2L, 8L), listOf("physical", "reserved", "available").map { historical[it].longValue() })
        val second = "stock-" + UUID.randomUUID()
        db.update("insert into plant(id,group_id,name) values(?,?,?)", second, group.value, second)
        read(route, 404, second)
        catalog.edit(group, Kind.PRODUCT, product.value, product.id)
        assertEquals(0L, read(route, plant = second)["physical"].longValue())
        read("products/${UUID.randomUUID()}", 404)
        val foreign = catalog.save(GroupId("grupo-demo"), Kind.PRODUCT, ItemInput(UUID.randomUUID().toString(), "Outro grupo"), null)
        read("products/${foreign.id}", 404)
        read("products", 403, "birigui")
        read(route, 403, "birigui")
    }

    /** Auditoria de UI: cada material da lista traz o saldo da fábrica, e o que ela nunca contou não se confunde com o zerado. */
    @Test fun theMaterialListCarriesTheBalanceAndTellsNeverCountedFromZero() {
        val category = item(Kind.CATEGORY, "Tintas").id
        val unit = item(Kind.UNIT, "Litro").id
        val (stocked, emptied, never) = listOf("Tinta azul", "Tinta verde", "Tinta rosa").map { item(Kind.MATERIAL, it, unit, category).id }
        fun send(path: String, body: Map<String, Any>) = mvc.put("/api/units/eduk/stock/materials/$path") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andExpect { status { isOk() } }
        send("$stocked/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "10.5"))
        val receipt = UUID.randomUUID()
        send("$emptied/receipts/$receipt", mapOf("unitId" to unit, "quantity" to "3"))
        send("$emptied/reversals/${UUID.randomUUID()}", mapOf("sourceId" to receipt))
        db.update(
            """insert into stock_reservation(plant_id,order_id,material_id,quantity,consumed,relinquished) values('eduk',?,?,4,1,0.5)""",
            UUID.randomUUID(),
            stocked,
        )
        val rows = read("materials").values().associateBy { it["id"].stringValue() }
        fun totals(material: UUID) = rows.getValue(material.toString()).let { row ->
            listOf("physical", "reserved", "available").map { row[it].stringValue() } + row["opened"].booleanValue()
        }
        assertEquals(listOf("10.5", "2.5", "8", true), totals(stocked))
        assertEquals(listOf("0", "0", "0", true), totals(emptied))
        assertEquals(listOf("0", "0", "0", false), totals(never))
        val detail = read("materials/$stocked")
        assertEquals(totals(stocked).dropLast(1), listOf("physical", "reserved", "available").map { detail[it].stringValue() })
        assertEquals(detail["unitCode"], rows.getValue(stocked.toString())["unitCode"])
        read("materials", 403, "birigui")
    }
}
