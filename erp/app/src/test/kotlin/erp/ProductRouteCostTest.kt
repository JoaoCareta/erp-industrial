package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Merge do #44 no #45: a simulação de custo do kit com roteiro do produto. O kit pela versão leva o tempo das etapas do produto
 * e o material das etapas; antes, a etapa do produto ficava fora dos minutos e a simulação quebrava ao pedir a taxa dela.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ProductRouteCostTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val productSheets: SheetService,
    val partSheets: PartSheetService,
) {
    private val account = UUID.randomUUID()
    private val group = GroupId("route-cost-group-$account")
    private val plant = "route-cost-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(issuer) }
    private val author = Actor("teste", "Engenharia")

    @BeforeEach fun factory() {
        db.createGroup(group.value)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group.value, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group.value,
            issuer,
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group.value, account)
    }

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name", "Família $name"), null) }
        return catalog.save(
            group,
            kind,
            ItemInput(
                name.uppercase(),
                name,
                if (unit ==
                    null
                ) {
                    "contagem"
                } else {
                    ""
                },
                true,
                family?.id,
                unit?.id,
            ),
            null,
        )
    }

    @Test fun theKitCostTakesTheProductRouteTimeAndTheStepMaterials() {
        val unit = item(Kind.UNIT, "UN")
        val (glue, box) = item(Kind.MATERIAL, "Cola", unit) to item(Kind.MATERIAL, "Caixa", unit)
        fun uses(material: Item, quantity: String) = StepParameter(
            ParameterKind.MATERIAL,
            material.value.name,
            materialId = material.id,
            unitId = unit.id,
            quantity = quantity.toBigDecimal(),
        )
        val minutes = StepParameter(ParameterKind.TIME, "Embalar", minutes = 2.toBigDecimal())
        val chalet = item(Kind.PART, "Chalé")
        val partDraft = partSheets.create(
            group,
            chalet.id,
            PartSheet(listOf(PartInput(glue.id, unit.id, perPiece = 1.toBigDecimal())), listOf(RouteStep("Montagem"))),
        )
        partSheets.publish(group, chalet.id, partDraft.id, partDraft.revision, author, PlantId("eduk"))
        val house = item(Kind.PART, "Casinha")
        val routed = PieceLine(house.id, 2, listOf(RouteStep("Montagem", parameters = listOf(uses(glue, "0.5")))))
        val packing = RouteStep("Pintura", parameters = listOf(minutes, uses(box, "1")))
        val sheet =
            Sheet(
                listOf(routed, PieceLine(chalet.id, 1)),
                listOf(MaterialLine(box.id, unit.id, 1.toBigDecimal())),
                productSteps = listOf(packing),
            )
        val kit = item(Kind.PRODUCT, "Vila")
        val draft = productSheets.create(group, kit.id, sheet)
        val version = productSheets.publish(group, kit.id, draft.id, draft.revision, author, PlantId("eduk"))
        val stages = listOf("Montagem", "Pintura").map { mapOf("name" to it, "rate" to "60") }
        val response = mvc.post("/api/units/$plant/costs/products/${kit.id}/versions/$version/simulation") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("method" to "last", "stages" to stages, "external" to "0"))
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        val quote = json.readTree(response.contentAsString)
        // Caixa: 1 direta + 1 da Pintura; Cola: 0,5 da etapa da linha com roteiro + 1 da ficha do Chalé.
        val materials = quote["materials"].values().associate { it["name"].stringValue() to it["quantity"].stringValue() }
        assertEquals(mapOf("Caixa" to "2", "Cola" to "1.5"), materials)
        val minutesByStage = quote["stages"].values().associate { it["name"].stringValue() to it["minutes"].stringValue() }
        assertEquals("2", minutesByStage["Pintura"])
    }
}
