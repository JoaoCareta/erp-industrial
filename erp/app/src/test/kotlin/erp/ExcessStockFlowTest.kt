package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.NegativeStock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * O excedente enviado ao estoque de peças (Decisões 2, 5 e 14 do plano do estoque de peças), na fábrica eduk semeada: o kit
 * leva 1 peça A, que corta (2 min, 2 L de tinta a R$ 1,00) e pinta (1 min); o Corte custa R$ 60,00/h e a Pintura R$ 30,00/h.
 * Cadastros, fichas, saldo e OS nascem dentro da transação do teste.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ExcessStockFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val negative: NegativeStock,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, if (unit == null) "contagem" else "", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, input, null)
    }

    private val liter by lazy { item(Kind.UNIT, "L") }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta", liter) }
    private val part by lazy { item(Kind.PART, "Peça A") }
    private val product by lazy { item(Kind.PRODUCT, "Kit") }
    private val parts = "$units/stock/parts"

    private fun send(path: String, body: Any? = null, status: Int = 200, post: Boolean = false): JsonNode {
        val response = (if (post) mvc.post(path) { carry(body) } else mvc.put(path) { carry(body) }).andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun MockHttpServletRequestDsl.carry(body: Any?) {
        with(admin)
        if (body != null) {
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /** Publica o kit, dá preço à tinta, grava as taxas e abre [paintStock] L; devolve a OS de 100 kits liberada. */
    private fun releasedOrder(paintStock: String = "300"): String {
        fun time(name: String, minutes: Int) = mapOf("kind" to "time", "name" to name, "minutes" to minutes)
        val painting = mapOf("kind" to "material", "name" to "Tinta", "materialId" to paint.id, "unitId" to liter.id, "quantity" to 2)
        val steps = listOf(
            mapOf("name" to "Corte", "parameters" to listOf(time("Corte", 2), painting)),
            mapOf("name" to "Pintura", "parameters" to listOf(time("Pintura", 1))),
        )
        val piece = mapOf("partId" to part.id, "quantity" to 1, "steps" to steps)
        val sheet = mapOf("pieces" to listOf(piece), "materials" to emptyList<Any>())
        val draft = send("$units/products/${product.id}/drafts", sheet, post = true)["id"].stringValue()
        send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true)
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "1"))
        send("$units/costs/stage-rates", mapOf("Corte" to "60", "Pintura" to "30"))
        send("$units/stock/materials/${paint.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to paintStock))
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to product.id, "version" to 1, "quantity" to 100))
        send("$order/release")
        return order
    }

    private fun report(order: String, step: Int, excessTo: String? = null, key: UUID = UUID.randomUUID(), status: Int = 200): UUID {
        val body = mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to 100, "excess" to 5, "excessTo" to excessTo)
        send("$order/reports/$key", body.filterValues { it != null }, status)
        return key
    }

    private fun reverse(order: String, report: UUID, status: Int = 200) =
        send("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report), status)

    private fun move(kind: String, stage: String? = null, quantity: Int = 5, origin: UUID? = null): UUID {
        val key = UUID.randomUUID()
        val body = mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem", "stage" to stage, "origin" to origin)
        send("$parts/${part.id}/movements/$key", body.filterValues { it != null })
        return key
    }

    private fun row() = read(parts).single { it["partId"].stringValue() == part.id.toString() }

    private fun cut() = row()["stages"].singleOrNull { it["stage"].stringValue() == "Corte" }

    private fun history() = read("$parts/${part.id}")["history"]["items"].toList()

    /** Corte de 100 + 5 ao estoque: R$ 210,00 de tinta ÷ 105 + 2 min a R$ 60,00/h = R$ 4,00 por peça em A·Corte. */
    @Test fun excessSentToStockEntersAtTheOrderAverageCost() {
        val order = releasedOrder()
        report(order, 0, "stock")
        val cut = checkNotNull(cut())
        assertEquals(listOf("5", "5", "4.00"), listOf("physical", "free", "averageCost").map { cut[it].asString() })
        val entry = history().single()
        val fields = listOf("kind", "stage", "orderId").map { entry[it].stringValue() }
        assertEquals(listOf("excess", "Corte", order.substringAfterLast('/')), fields)
        assertEquals(0L, row()["physical"].longValue())
    }

    /** Na última etapa o excedente entra pronto, uma vez: 100 do lote (concluídas) + 5 do movimento, a R$ 4,50. */
    @Test fun excessAtTheLastStepEntersAsReadyOnce() {
        val order = releasedOrder()
        report(order, 0, "next")
        report(order, 1)
        val ready = row()
        assertEquals(listOf(105L, "4.50"), listOf(ready["physical"].longValue(), ready["averageCost"].stringValue()))
        assertEquals(100L, read("$parts/${part.id}")["produced"].longValue())
        assertEquals(null, cut())
        val capacity = read("$units/planning/products/${product.id}/versions/1/capacity")["parts"].single()
        assertEquals(105L, capacity["ready"].longValue())
    }

    /** A tinta reservada são 200 L; o corte do excedente leva 210 L: o apontamento passa e o estoque fica negativo com alerta. */
    @Test fun excessBeyondTheReservationLeavesTheMaterialNegative() {
        val order = releasedOrder(paintStock = "200")
        report(order, 0, "stock")
        assertEquals("-10", read("$units/stock/materials/${paint.id}")["physical"].stringValue())
        val alert = negative.alerts(PlantId("eduk")).single { it.materialId == paint.id }
        assertEquals(order.substringAfterLast('/'), alert.orderId.toString())
    }

    /** O previsto exato do Kanban conta o excedente nos insumos por peça: 105 peças × 2 L. */
    @Test fun plannedMaterialsRouteCountsTheExcess() {
        val order = releasedOrder()
        val planned = read("$order/planned-materials?pieceIndex=0&stepIndex=0&quantity=100&excess=5").single()
        assertEquals("210", planned["quantity"].stringValue())
        assertEquals("200", read("$order/planned-materials?pieceIndex=0&stepIndex=0&quantity=100").single()["quantity"].stringValue())
    }

    /** O estorno tira o excedente de A·Corte; com as 5 já perdidas, é recusado e nada muda. */
    @Test fun reversingAReportUndoesItsStockEntry() {
        val order = releasedOrder()
        val cutReport = report(order, 0, "stock")
        val loss = move("loss", "Corte")
        val refused = reverse(order, cutReport, 409)
        assertEquals("O excedente deste apontamento já saiu do estoque", refused["error"].stringValue())
        assertEquals(0L, checkNotNull(cut())["physical"].longValue())
        assertEquals(null, read("$order/execution")["reports"].single()["reversed"])
        move("reversal", "Corte", origin = loss)
        reverse(order, cutReport)
        assertEquals(0L, checkNotNull(cut())["physical"].longValue())
        val undone = history().first()
        assertEquals(listOf("reversal", order.substringAfterLast('/')), listOf("kind", "orderId").map { undone[it].stringValue() })
    }

    /** 100 + 5 prontas: com 104 livres o estorno é recusado; com 105, aceito, e a pronta volta a zero. */
    @Test fun reversingTheLastStepCountsReadyOnce() {
        val order = releasedOrder()
        report(order, 0, "next")
        val last = report(order, 1)
        move("reserve", quantity = 1)
        assertEquals("As peças deste apontamento já seguiram no roteiro", reverse(order, last, 409)["error"].stringValue())
        move("release", quantity = 1)
        reverse(order, last)
        assertEquals(listOf(0L, 0L), listOf(row()["physical"].longValue(), row()["free"].longValue()))
    }

    /** A repetição do apontamento não põe o excedente de novo; o destino desconhecido é recusado. */
    @Test fun reportReplayDoesNotEnterTwice() {
        val order = releasedOrder()
        val key = report(order, 0, "stock")
        report(order, 0, "stock", key)
        assertEquals(1, history().count { it["kind"].stringValue() == "excess" })
        assertEquals(5L, checkNotNull(cut())["physical"].longValue())
        val unknown = mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 1, "excessTo" to "lixo")
        val refused = send("$order/reports/${UUID.randomUUID()}", unknown, 400)
        assertEquals("Destino do excedente inválido", refused["error"].stringValue())
    }
}
