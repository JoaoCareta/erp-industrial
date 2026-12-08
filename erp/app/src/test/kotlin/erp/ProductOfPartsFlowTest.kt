package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SubproductSheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.SubproductMaterial
import erp.engineering.domain.SubproductSheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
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
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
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
    val subproducts: SubproductSheetService,
    val parts: PartSheetService,
    val production: ProductionCatalog,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)
    private val author = Actor("teste", "Engenharia")

    private fun item(kind: Kind, name: String, unit: Item? = null, subproduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id, isSubproduct = subproduct)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, subproduct = true) }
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
    private fun partSheet(perPlate: Int) = PartSheet(
        listOf(PartInput(painted.id, plate.id, plate = true)),
        listOf("Corte Laser"),
        piecesPerPlate = perPlate,
        minutesPerCut = (perPlate * 2).toBigDecimal().movePointLeft(1),
    )

    private fun publishPart(part: Item, perPlate: Int): Int {
        val draft = parts.create(group, part.id, partSheet(perPlate))
        return parts.publish(group, part.id, draft.id, draft.revision, author)
    }

    /** A Vila Natalina 2 do plano: 1 Chalé, 2 Casinhas e a caixa como item direto. */
    private fun kit() = mapOf(
        "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
        "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
    )

    private fun draft(sheet: Any): UUID = UUID.fromString(ok(send("$units/products/${product.id}/drafts", sheet))["id"].stringValue())

    private fun publication(draft: UUID) = send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1))

    private fun publishPlan(): Int {
        val materialsOnly = SubproductSheet(
            listOf(SubproductMaterial(raw.id, plate.id, "1".toBigDecimal()), SubproductMaterial(paint.id, liter.id, "0.15".toBigDecimal())),
            listOf("Pintura"),
        )
        val sheet = subproducts.create(group, painted.id, materialsOnly)
        subproducts.publish(group, painted.id, sheet.id, sheet.revision, author)
        publishPart(chalet, 33)
        publishPart(house, 49)
        return ok(publication(draft(kit()))).intValue()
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
        assertEquals(listOf(33, 49), body["partSheets"].values().map { it["snapshot"]["sheet"]["piecesPerPlate"].intValue() })
        val sheet = production.sheet(group, product.id, 1)
        assertEquals(listOf("Chalé A Branca" to 1, "Casinha Branca" to 2), sheet.pieces.map { it.name to it.perKit })
        assertEquals(listOf(listOf("Corte Laser")), sheet.pieces.map { it.steps }.distinct())
        assertEquals(listOf("Caixa" to "1", "Placa branca pintada" to "0.071119"), sheet.materials.map { it.name to it.perKit.toString() })
        assertEquals(mapOf("Corte Laser" to "0.3"), sheet.stageMinutes.mapValues { it.value.toString() })
        val next = ok(publication(draft(kit()))).intValue()
        assertEquals("0.07415", production.sheet(group, product.id, next).materials[1].perKit.toString())
    }

    private fun refused(response: MockHttpServletResponse, status: Int, message: String) {
        assertEquals(status, response.status, response.contentAsString)
        assertEquals(message, json.readTree(response.contentAsString)["error"].stringValue())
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
        catalog.save(group, Kind.PART, house.value.copy(active = false), house.id)
        refused(publication(draft), 400, "Cadastro inativo: ${house.value.code}")
    }
}
