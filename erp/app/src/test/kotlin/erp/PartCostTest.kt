package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.IntermediateProductSheetService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Composição, 3.3: o custo por peça na fábrica eduk semeada. Cadastros, fichas e preços nascem dentro da transação do teste
 * (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PartCostTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val intermediateProducts: IntermediateProductSheetService,
    val parts: PartSheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)
    private val author = Actor("teste", "Engenharia")

    private fun item(kind: Kind, name: String, unit: Item? = null, intermediateProduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input =
            ItemInput(
                "$name-$code",
                name,
                "contagem",
                categoryId = family?.id,
                unitId = unit?.id,
                isIntermediateProduct = intermediateProduct,
            )
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }

    private fun line(material: Item, perUnit: String) =
        IntermediateProductMaterial(material.id, checkNotNull(material.value.unitId), perUnit.toBigDecimal())

    private fun price(material: Item, unitPrice: String) {
        val response = mvc.put("$units/purchases/prices/${material.id}") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("unitId" to material.value.unitId, "unitPrice" to unitPrice))
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
    }

    private fun cost(item: UUID, draft: UUID? = null): JsonNode {
        val query = "method=last" + draft?.let { "&draft=$it" }.orEmpty()
        val response = mvc.get("$units/costs/items/$item?$query") { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)["cost"]
    }

    /** A peça do plano com [perPlate] peças por placa de placa pintada; o corte não tem minutos, e o custo é só de material. */
    private fun partSheet(perPlate: Int) = PartSheet(listOf(yieldInput(painted, perPlate)), listOf(RouteStep("Corte Laser")))

    private fun publishPart(name: String, perPlate: Int): Item {
        val part = item(Kind.PART, name)
        val draft = parts.create(group, part.id, partSheet(perPlate))
        parts.publish(group, part.id, draft.id, draft.revision, author, PlantId("eduk"))
        return part
    }

    /**
     * A peça custa a fração de placa pintada pelo custo calculado da ficha dela. Com os preços do plano (R$ 39,60 a placa crua
     * e R$ 30,00 o litro de tinta), o Chalé (33 por placa) custa R$ 1,34 e a Casinha (49 por placa), R$ 0,90; a tinta a
     * R$ 40,00 os leva a R$ 1,38 e R$ 0,93, sem republicar nenhuma ficha.
     */
    @Test fun thePartsOfThePlanCostTheirShareOfThePaintedPlate() {
        val materialsOnly = IntermediateProductSheet(listOf(line(raw, "1"), line(paint, "0.15")), listOf(RouteStep("Pintura")))
        val draft = intermediateProducts.create(group, painted.id, materialsOnly)
        intermediateProducts.publish(group, painted.id, draft.id, draft.revision, author, PlantId("eduk"))
        price(raw, "39.60")
        price(paint, "30")
        val plan = listOf(publishPart("Chalé A Branca", 33), publishPart("Casinha Branca", 49))
        fun totals() = plan.map { cost(it.id)["total"].stringValue() }
        assertEquals(listOf("1.34", "0.90"), totals())
        val board = cost(plan[0].id)["inputs"].single()
        val shown = listOf("name", "quantity", "unitCost", "amount").map { board[it].stringValue() }
        assertEquals(listOf("Placa branca pintada", "0.030303", "44.10", "1.34"), shown)
        price(paint, "40")
        assertEquals(listOf("1.38", "0.93"), totals())
        // O rascunho salvo da peça também tem custo antes de publicar: a peça com 30 por placa custaria R$ 1,52.
        val next = parts.create(group, plan[0].id, partSheet(30))
        assertEquals("1.52", cost(plan[0].id, next.id)["total"].stringValue())
    }

    /**
     * A FRENTE E FUNDO com os campos do cliente: o MDF de R$ 5,90 que rende 3 peças custa R$ 1,97 por peça, e 11 min a cada 6
     * peças são 1,833333 min. A ficha antiga, do bloco do laser, custa o mesmo.
     */
    @Test fun theInputThatYieldsThreePiecesCostsAThirdOfTheBoard() {
        price(raw, "5.90")
        val free = PartSheet(listOf(yieldInput(raw, 3)), listOf(cutStep(11.toBigDecimal(), 6)))
        val block = LegacyCut(plates = setOf(raw.id), piecesPerPlate = 3, minutesPerCut = 11.toBigDecimal())
            .part(PartSheet(listOf(PartInput(raw.id, plate.id)), listOf(RouteStep("Corte Laser"))))
        val part = item(Kind.PART, "Frente e fundo")
        val (byFields, byBlock) = listOf(free, block).map { cost(part.id, parts.create(group, part.id, it).id) }
        assertEquals("1.97", byFields["inputs"].single()["amount"].stringValue())
        assertEquals("1.833333", byFields["stages"].single()["minutes"].stringValue())
        assertEquals(byBlock, byFields)
    }
}
