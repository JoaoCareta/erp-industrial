package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.SubproductMaterial
import erp.engineering.domain.SubproductSheet
import erp.shared.kernel.GroupId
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
 * Composição, Fase 6: a OS de subproduto, aberta pela ficha publicada do subproduto (sem produto de mentira), na fábrica eduk
 * semeada. Cadastros, fichas, saldo e OS nascem dentro da transação do teste, e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SubproductOrderFlowTest @Autowired constructor(val mvc: MockMvc, val json: ObjectMapper, val catalog: CatalogService) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null, subproduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id, isSubproduct = subproduct)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, subproduct = true) }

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

    private fun status(response: MockHttpServletResponse) = response.status

    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    private fun line(material: Item, perUnit: String) =
        SubproductMaterial(material.id, checkNotNull(material.value.unitId), BigDecimal(perUnit))

    /** A Placa branca pintada: 1 placa crua e 0,15 L de tinta por placa, pintada em 10 minutos. */
    private fun publishSubproduct() {
        val sheet = SubproductSheet(listOf(line(raw, "1"), line(paint, "0.15")), listOf("Pintura"), mapOf("Pintura" to BigDecimal.TEN))
        val path = "$units/subproducts/${painted.id}"
        val draft = ok(post("$path/drafts", sheet))["id"].stringValue()
        ok(post("$path/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    private fun stockOf(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun JsonNode.rows(vararg fields: String) = values().map { row ->
        fields.map { row[it]?.takeUnless { node -> node.isNull }?.asString() }
    }

    private fun ids(path: String) = read(path).values().map { it["productId"].stringValue() }

    /**
     * Composição, 6.1: a ficha publicada do subproduto aparece entre os produtos da OS, com a unidade dele, e abre a OS de
     * subproduto: uma peça com o nome do subproduto (1 por unidade, sem peça cadastrada), as matérias-primas e o próprio
     * subproduto como destino. A peça sem cadastro não quebra o Kanban, a separação (recusa: a OS não produz kits), Terceiros
     * (a peça não vai, nem o kit) e o Planejamento (que lista e calcula só fichas de kit).
     */
    @Test fun theSubproductSheetOpensAnOrderThatProducesTheSubproduct() {
        publishSubproduct()
        val listed = read("$orders/products").single { it["productId"].stringValue() == painted.id.toString() }
        assertEquals(
            listOf("Placa branca pintada", plate.value.code),
            listOf(listed["name"].stringValue(), listed["outputUnitCode"].stringValue()),
        )
        val id = UUID.randomUUID()
        val order = ok(put("$orders/$id", mapOf("productId" to painted.id, "version" to 1, "quantity" to 4)))
        assertEquals(listOf(listOf("Placa branca pintada", "1", null)), order["pieces"].rows("name", "perKit", "partId"))
        assertEquals(
            listOf(listOf("Placa crua", "4"), listOf("Tinta branca", "0.6")),
            read("$orders/$id/materials").rows("name", "required"),
        )
        assertEquals(painted.id.toString(), order["output"]["materialId"].stringValue())
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        assertTrue(read("$orders/kanban").any { it["orderId"].stringValue() == id.toString() })
        assertEquals(409, status(put("$units/planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 1))))
        val choice = read("$units/outsourcing/orders").single { it["id"].stringValue() == id.toString() }
        assertEquals(listOf(listOf("Placa branca pintada", "false")), choice["pieces"].rows("name", "registered"))
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "quantity" to 1,
            "date" to "2026-12-08",
            "partner" to "Pintura",
            "unitPrice" to "1.00",
        )
        for (unit in listOf("piece", "kit")) {
            assertEquals(409, status(put("$units/outsourcing/${UUID.randomUUID()}", dispatch + ("contractUnit" to unit))))
        }
        assertTrue(painted.id.toString() !in ids("$units/planning/products"))
        assertEquals(
            404,
            status(
                mvc.get("$units/planning/products/${painted.id}/versions/1/capacity") {
                    with(admin)
                }.andReturn().response,
            ),
        )
        assertTrue(painted.id.toString() !in ids("$units/costs/products"))
    }

    /** Os preços do plano (R$ 39,60 a placa crua e R$ 30,00 o litro de tinta) e R$ 30,00 a hora de pintura: R$ 49,10 a placa. */
    private fun prices() {
        ok(put("$units/purchases/prices/${raw.id}", mapOf("unitPrice" to "39.60")))
        ok(put("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "30")))
        ok(put("$units/costs/stage-rates", mapOf("Pintura" to "30")))
    }

    private fun createSubproductOrder(quantity: Int): UUID =
        UUID.randomUUID().also { ok(put("$orders/$it", mapOf("productId" to painted.id, "version" to 1, "quantity" to quantity))) }

    /**
     * Composição, 6.2: sem estimativa, a OS de subproduto traz preenchido o custo calculado da ficha dele (R$ 49,10, a precisão
     * cheia só arredonda na exibição) com a origem "Ficha do subproduto V1"; sem preço, nada a sugerir. A estimativa registrada
     * segue a mesma regra de antes, e a sugestão some.
     */
    @Test fun theSubproductOrderEstimateComesFilledWithTheCalculatedCost() {
        publishSubproduct()
        val costs = "$units/costs/internal-orders/${createSubproductOrder(4)}"
        assertTrue(read(costs)["suggestion"].isNull)
        prices()
        val suggestion = read(costs)["suggestion"]
        val expected = listOf("49.10", "Ficha do subproduto V1")
        assertEquals(expected, listOf(suggestion["unitCost"].stringValue(), suggestion["source"].stringValue()))
        ok(put("$costs/estimate", mapOf("unitCost" to "49.10", "source" to "Ficha do subproduto V1")))
        val estimated = read(costs)
        assertEquals(expected, listOf(estimated["estimatedUnitCost"].stringValue(), estimated["estimateSource"].stringValue()))
        assertTrue(estimated["suggestion"].isNull)
    }
}
