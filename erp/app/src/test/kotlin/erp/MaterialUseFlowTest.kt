package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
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
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Composição, Fase 7: a baixa automática do material no apontamento, com a Vila Natalina 2 do plano na fábrica eduk semeada.
 * O Chalé leva a placa pintada no corte (33 por placa) e 0,5 g de cola na montagem; a Casinha, a placa no corte (49 por
 * placa); a caixa é item direto. Cadastros, fichas, saldo e OS nascem dentro da transação do teste.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaterialUseFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val gram by lazy { item(Kind.UNIT, "G") }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val glue by lazy { item(Kind.MATERIAL, "Cola", gram) }
    private val product by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val house by lazy { item(Kind.PART, "Casinha Branca") }

    private fun put(path: String, body: Any? = null): MockHttpServletResponse = mvc.put(path) {
        with(admin)
        if (body != null) {
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }.andReturn().response

    private fun post(path: String, body: Any): MockHttpServletResponse = mvc.post(path) {
        with(admin)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andReturn().response

    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    private fun publishPart(part: Item, perPlate: Int, steps: List<String>, vararg others: PartInput) {
        val sheet = PartSheet(
            listOf(PartInput(painted.id, plate.id, plate = true)) + others,
            steps,
            piecesPerPlate = perPlate,
            minutesPerCut = (perPlate * 2).toBigDecimal().movePointLeft(1),
        )
        val draft = parts.create(group, part.id, sheet)
        parts.publish(group, part.id, draft.id, draft.revision, Actor("teste", "Engenharia"))
    }

    /** A Vila Natalina 2: 1 Chalé (placa no corte, cola na montagem), 2 Casinhas (placa no corte) e a caixa direta. */
    private fun publishVillage() {
        publishPart(chalet, 33, listOf("Corte Laser", "Montagem"), PartInput(glue.id, gram.id, "0.5".toBigDecimal(), "Montagem"))
        publishPart(house, 49, listOf("Corte Laser"))
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
        )
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    private fun create(kits: Int): String {
        val id = UUID.randomUUID()
        ok(put("$orders/$id", mapOf("productId" to product.id, "version" to 1, "quantity" to kits)))
        return "$orders/$id"
    }

    private fun JsonNode.texts(vararg fields: String) = fields.map { this[it]?.takeUnless(JsonNode::isNull)?.asString() }

    /**
     * Composição, 7.1: a OS copia de cada peça os insumos com a etapa "Consumido em": a placa no corte, pelas peças por placa
     * e as 2 placas de cada corte; a cola na montagem, por peça. A caixa, item direto, não é insumo de peça.
     */
    @Test fun theOrderCopiesTheInputsOfEachPartWithTheirStep() {
        publishVillage()
        val pieces = read(create(100))["pieces"]
        val fields = arrayOf("materialId", "step", "perPiece", "piecesPerPlate", "platesPerCut")
        assertEquals(
            listOf(
                listOf(
                    listOf(painted.id.toString(), "Corte Laser", null, "33", "2"),
                    listOf(glue.id.toString(), "Montagem", "0.5", null, null),
                ),
                listOf(listOf(painted.id.toString(), "Corte Laser", null, "49", "2")),
            ),
            pieces.values().map { piece -> piece["inputs"].values().map { it.texts(*fields) } },
        )
    }
}
