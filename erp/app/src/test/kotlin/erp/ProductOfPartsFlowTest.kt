package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.IntermediateProductSheetService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/**
 * Composição, Fase 4: o produto feito de peças na fábrica eduk semeada. Cadastros e fichas nascem dentro da transação do
 * teste (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProductOfPartsFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val intermediateProducts: IntermediateProductSheetService,
    val parts: PartSheetService,
    val production: ProductionCatalog,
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
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val product by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val house by lazy { item(Kind.PART, "Casinha Branca") }

    private fun send(path: String, body: Any): MockHttpServletResponse = mvc.post(path) {
        with(admin)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andReturn().response

    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    /** A peça com [perPlate] peças por placa de placa pintada, cortada a [perPlate] × 0,2 min por corte (0,1 min por peça). */
    private fun partSheet(perPlate: Int) = cutPart(painted, perPlate)

    private fun publishPart(part: Item, perPlate: Int): Int {
        val draft = parts.create(group, part.id, partSheet(perPlate))
        return parts.publish(group, part.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    /** A Vila Natalina 2 do plano: 1 Chalé, 2 Casinhas e a caixa como item direto. */
    private fun kit() = mapOf(
        "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
        "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
    )

    private fun draft(sheet: Any): UUID = UUID.fromString(ok(send("$units/products/${product.id}/drafts", sheet))["id"].stringValue())

    private fun publication(draft: UUID) = send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1))

    private fun publishPlan(): Int {
        val materialsOnly = IntermediateProductSheet(
            listOf(
                IntermediateProductMaterial(raw.id, plate.id, "1".toBigDecimal()),
                IntermediateProductMaterial(paint.id, liter.id, "0.15".toBigDecimal()),
            ),
            listOf(RouteStep("Pintura")),
        )
        val sheet = intermediateProducts.create(group, painted.id, materialsOnly)
        intermediateProducts.publish(group, painted.id, sheet.id, sheet.revision, author, PlantId("eduk"))
        publishPart(chalet, 33)
        publishPart(house, 49)
        return ok(publication(draft(kit()))).intValue()
    }

    /**
     * Revisão 2: Custos lista uma vez cada etapa das fichas vigentes, do kit, da peça e do produto intermediário, para o R$/hora de cada
     * uma, também a da peça e a do produto intermediário que nenhum kit usa, cujo custo calculado depende dela.
     */
    @Test fun costsListsTheStagesOfEverySheetInForce() {
        publishPlan()
        val lonePart = item(Kind.PART, "Telhado solto")
        val draft = parts.create(group, lonePart.id, partSheet(10).copy(steps = listOf(RouteStep("Lixa $code", "pintura"))))
        parts.publish(group, lonePart.id, draft.id, draft.revision, author, PlantId("eduk"))
        val varnished = item(Kind.MATERIAL, "Placa envernizada", plate, intermediateProduct = true)
        val sheet =
            IntermediateProductSheet(
                listOf(IntermediateProductMaterial(raw.id, plate.id, BigDecimal.ONE)),
                listOf(RouteStep("Verniz $code", "pintura")),
            )
        val loneIntermediateProduct = intermediateProducts.create(group, varnished.id, sheet)
        intermediateProducts.publish(
            group,
            varnished.id,
            loneIntermediateProduct.id,
            loneIntermediateProduct.revision,
            author,
            PlantId("eduk"),
        )
        val stages = read("$units/costs/stages").values().map { it.stringValue() }
        assertTrue(stages.containsAll(listOf("Corte Laser", "Pintura", "Lixa $code", "Verniz $code")), stages.toString())
        assertEquals(stages.distinct(), stages)
    }

    /**
     * A publicação congela a ficha de cada peça e calcula o kit: a Produção lê o roteiro da peça e os materiais e os minutos
     * do kit, como sempre leu. A placa pintada por kit (1/33 + 2/49) vai com as seis casas do estoque. Republicar a ficha da
     * peça não muda a versão do produto já publicada (ADR 0004).
     */
    @Test fun thePublicationFreezesThePartSheetsAndProductionReadsTheKit() {
        assertEquals(1, publishPlan())
        assertEquals(2, publishPart(chalet, 30))
        val body = read("$units/products/${product.id}/versions/1")
        assertEquals(listOf(1, 1), body["partSheets"].values().map { it["version"].intValue() })
        assertEquals(listOf(33, 49), body["partSheets"].values().map { it["snapshot"]["sheet"]["inputs"][0]["piecesPerUnit"].intValue() })
        val sheet = production.sheet(group, product.id, 1)
        assertEquals(listOf("Chalé A Branca" to 1, "Casinha Branca" to 2), sheet.pieces.map { it.name to it.perKit })
        assertEquals(listOf(listOf("Corte Laser")), sheet.pieces.map { piece -> piece.steps.map { it.name } }.distinct())
        assertEquals(listOf("Caixa" to "1", "Placa branca pintada" to "0.071119"), sheet.materials.map { it.name to it.perKit.toString() })
        assertEquals(mapOf("Corte Laser" to "0.3"), sheet.stageMinutes.mapValues { it.value.toString() })
        val next = ok(publication(draft(kit()))).intValue()
        assertEquals("0.07415", production.sheet(group, product.id, next).materials[1].perKit.toString())
    }

    /**
     * Composição, 4.8: o editor mostra o calculado do kit do rascunho salvo, com as peças que já têm ficha publicada: os
     * materiais com as seis casas do estoque e os minutos por etapa. As que ainda não têm aparecem pelo nome, fora da conta.
     */
    @Test fun theEditorPreviewsTheKitOfTheSavedDraft() {
        publishPart(chalet, 33)
        val draft = draft(kit())
        val path = "$units/products/${product.id}/drafts/$draft/preview"
        fun materials(preview: JsonNode) =
            preview["materials"].values().map { line -> listOf("name", "unitCode", "perKit").map { line[it].stringValue() } }
        val partial = read(path)
        val (cx, pl) = listOf(box.value.code, plate.value.code)
        assertEquals(listOf(listOf("Caixa", cx, "1"), listOf("Placa branca pintada", pl, "0.030303")), materials(partial))
        assertEquals(mapOf("Corte Laser" to "0.1"), partial["stageMinutes"].properties().associate { it.key to it.value.stringValue() })
        assertEquals(listOf("Casinha Branca"), partial["pending"].values().map { it.stringValue() })
        publishPart(house, 49)
        val whole = read(path)
        assertEquals(listOf("1", "0.071119"), materials(whole).map { it[2] })
        assertEquals("0.3", whole["stageMinutes"]["Corte Laser"].stringValue())
        assertEquals(0, whole["pending"].size())
        val missing = mvc.get("$units/products/${product.id}/drafts/${UUID.randomUUID()}/preview") { with(admin) }.andReturn()
        assertEquals(404, missing.response.status)
    }

    /**
     * A versão publicada mostra o calculado do kit como o rascunho mostrava: os materiais que vêm das fichas das peças
     * congeladas nela (a placa pintada por kit, 1/33 + 2/49) e os minutos por etapa, sem peça pendente. Versão ausente: 404.
     */
    @Test fun thePublishedVersionShowsTheKitCalculatedFromThePartSheets() {
        assertEquals(1, publishPlan())
        val preview = read("$units/products/${product.id}/versions/1/preview")
        val materials = preview["materials"].values().map { line -> listOf("name", "perKit").map { line[it].stringValue() } }
        assertEquals(listOf(listOf("Caixa", "1"), listOf("Placa branca pintada", "0.071119")), materials)
        assertEquals("0.3", preview["stageMinutes"]["Corte Laser"].stringValue())
        assertEquals(0, preview["pending"].size())
        val missing = mvc.get("$units/products/${product.id}/versions/99/preview") { with(admin) }.andReturn()
        assertEquals(404, missing.response.status)
    }

    private fun refused(response: MockHttpServletResponse, status: Int, message: String) {
        assertEquals(status, response.status, response.contentAsString)
        assertEquals(Text.sentence(message), json.readTree(response.contentAsString)["error"].stringValue())
    }

    /**
     * Composição, 4.3: o rascunho com uma peça sem ficha publicada é gravado, mas a publicação do produto recusa, pelo nome
     * da peça; a peça inativa recusa como sempre recusou.
     */
    @Test fun aPartWithoutPublishedSheetOrInactiveRefusesThePublication() {
        publishPart(chalet, 33)
        val draft = draft(kit())
        refused(publication(draft), 409, "Publique a ficha da peça Casinha Branca antes de publicar o produto")
        publishPart(house, 49)
        catalog.edit(group, Kind.PART, house.value.copy(active = false), house.id)
        refused(publication(draft), 400, "Cadastro inativo: ${house.value.code}")
    }

    private fun put(path: String, body: Any) = ok(
        mvc.put(path) {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andReturn().response,
    )

    private fun price(material: Item, unitPrice: String) =
        put("$units/purchases/prices/${material.id}", mapOf("unitId" to material.value.unitId, "unitPrice" to unitPrice))

    private fun cost(draft: UUID? = null): JsonNode =
        read("$units/costs/items/${product.id}?method=last" + draft?.let { "&draft=$it" }.orEmpty())["cost"]

    private fun simulated(version: Int, rate: String = "0"): JsonNode {
        val estimate = mapOf("method" to "last", "stages" to listOf(mapOf("name" to "Corte Laser", "rate" to rate)), "external" to "0")
        return ok(send("$units/costs/products/${product.id}/versions/$version/simulation", estimate))
    }

    /**
     * Composição, 4.4: o custo do kit do plano é R$ 5,14, com uma linha por peça e por item direto, e a simulação, que soma os
     * materiais e os minutos do kit, dá o mesmo; a tinta a R$ 40,00 leva os dois a R$ 5,24, sem republicar nenhuma ficha. O
     * rascunho salvo também tem custo antes de publicar. Com o corte a R$ 60,00/h, os 0,3 min das peças contam na mão de obra
     * do kit, e o custo do item bate com a simulação subtotal a subtotal (correção 1 da Fase 4A).
     */
    @Test fun theKitOfThePlanCostsTheSameByItsPartsAndInTheSimulation() {
        val version = publishPlan()
        // O exemplo do plano é só de materiais: o corte das peças entra a R$ 0,00/h.
        put("$units/costs/stage-rates", mapOf("Corte Laser" to "0"))
        price(raw, "39.60")
        price(paint, "30")
        price(carton, "2")
        val kit = cost()
        assertEquals("5.14", kit["total"].stringValue())
        val lines = kit["inputs"].values().map { line -> listOf("name", "quantity", "unitCost", "amount").map { line[it].stringValue() } }
        assertEquals(
            listOf(
                listOf("Chalé A Branca", "1", "1.34", "1.34"),
                listOf("Casinha Branca", "2", "0.90", "1.80"),
                listOf("Caixa", "1", "2.00", "2.00"),
            ),
            lines,
        )
        assertEquals(listOf(true, true, false), kit["inputs"].values().map { it["unitCode"].isNull })
        val quote = simulated(version)
        assertEquals("5.14", quote["materialTotal"].stringValue())
        assertEquals(listOf("0.071119", "1"), quote["materials"].values().map { it["quantity"].stringValue() })
        price(paint, "40")
        assertEquals(listOf("5.24", "5.24"), listOf(cost()["total"].stringValue(), simulated(version)["materialTotal"].stringValue()))
        val pieces = listOf(mapOf("partId" to chalet.id, "quantity" to 2), mapOf("partId" to house.id, "quantity" to 2))
        val twoChalets = mapOf("pieces" to pieces)
        assertEquals("6.62", cost(draft(twoChalets + mapOf("materials" to kit()["materials"])))["total"].stringValue())
        put("$units/costs/stage-rates", mapOf("Corte Laser" to "60"))
        val labored = cost()
        assertEquals(listOf("5.24", "0.30", "5.54"), listOf("materials", "labor", "total").map { labored[it].stringValue() })
        val stage = labored["stages"].values().single()
        assertEquals(listOf("Corte Laser", "0.3", "0.30"), listOf("name", "minutes", "amount").map { stage[it].stringValue() })
        val laborQuote = simulated(version, "60")
        assertEquals(listOf("5.24", "0.30"), listOf("materialTotal", "labor").map { laborQuote[it].stringValue() })
    }
}
