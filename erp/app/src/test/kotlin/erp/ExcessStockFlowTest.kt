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
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.UnitCost
import erp.stock.api.NegativeStock
import erp.stock.api.PartDemand
import erp.stock.api.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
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
    val partSheets: PartSheetService,
    val db: JdbcTemplate,
    val demand: PartDemand,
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

    /**
     * Publica o kit com [paintPerKit] L de tinta no Corte, dá preço à tinta, grava as taxas e abre [paintStock] L; devolve a OS
     * de 100 kits liberada.
     */
    private fun releasedOrder(paintStock: String = "300", output: Item? = null, paintPerKit: Any = 2): String {
        fun time(name: String, minutes: Int) = mapOf("kind" to "time", "name" to name, "minutes" to minutes)
        val painting = mapOf(
            "kind" to "material",
            "name" to "Tinta",
            "materialId" to paint.id,
            "unitId" to liter.id,
            "quantity" to paintPerKit,
        )
        val steps = listOf(
            mapOf("name" to "Corte", "parameters" to listOf(time("Corte", 2), painting)),
            mapOf("name" to "Pintura", "parameters" to listOf(time("Pintura", 1))),
        )
        val piece = mapOf("partId" to part.id, "quantity" to 1, "steps" to steps)
        val produced = output?.let { mapOf("materialId" to it.id, "unitId" to liter.id) }
        val sheet = mapOf("pieces" to listOf(piece), "materials" to emptyList<Any>(), "output" to produced).filterValues { it != null }
        val draft = send("$units/products/${product.id}/drafts", sheet, post = true)["id"].stringValue()
        send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true)
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "1"))
        send("$units/costs/stage-rates", mapOf("Corte" to "60", "Pintura" to "30"))
        send("$units/stock/materials/${paint.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to paintStock))
        return anotherOrder()
    }

    /** Outra OS de 100 kits do kit publicado, liberada; [withShortage] libera mesmo com falta. */
    private fun anotherOrder(withShortage: Boolean = false): String {
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to product.id, "version" to 1, "quantity" to 100))
        send("$order/release", mapOf("withShortage" to withShortage))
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

    /**
     * A peça pela ficha dela, 2 por kit: o Corte leva 1 min por peça mais 1 min de tempo padrão e 1 L de tinta por peça. O lote
     * de 200 mais 5 ao estoque: R$ 205,00 ÷ 205 + 2 min a R$ 60,00/h = R$ 3,00, os minutos por peça sem dividir pelo kit.
     */
    @Test fun aPartSheetExcessCostsItsMinutesPerPiece() {
        val sheeted = item(Kind.PART, "Peça B")
        val kit = item(Kind.PRODUCT, "Kit B")
        val time = StepParameter(ParameterKind.TIME, "Corte", minutes = BigDecimal.ONE)
        val steps = listOf(RouteStep("Corte", parameters = listOf(time)), RouteStep("Pintura"))
        val sheet = PartSheet(listOf(PartInput(paint.id, liter.id, BigDecimal.ONE, "Corte")), steps, mapOf("Corte" to BigDecimal.ONE))
        val draft = partSheets.create(group, sheeted.id, sheet)
        partSheets.publish(group, sheeted.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        val pieces = mapOf("pieces" to listOf(mapOf("partId" to sheeted.id, "quantity" to 2)), "materials" to emptyList<Any>())
        val kitDraft = send("$units/products/${kit.id}/drafts", pieces, post = true)["id"].stringValue()
        send("$units/products/${kit.id}/drafts/$kitDraft/publication", mapOf("revision" to 1), post = true)
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "1"))
        send("$units/costs/stage-rates", mapOf("Corte" to "60"))
        send("$units/stock/materials/${paint.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to "300"))
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to kit.id, "version" to 1, "quantity" to 100))
        send("$order/release")
        val body = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 200, "excess" to 5, "excessTo" to "stock")
        send("$order/reports/${UUID.randomUUID()}", body)
        val row = read(parts).single { it["partId"].stringValue() == sheeted.id.toString() }
        assertEquals("3.00", row["stages"].single { it["stage"].stringValue() == "Corte" }["averageCost"].asString())
    }

    /**
     * Produto com saída (OS de intermediário cuja peça é cadastrada): o excedente pronto vai ao estoque de peças, como no kit,
     * e a conferência não o conta. Uma peça sem etapas (OS antiga) não derruba a conferência nem o estorno.
     */
    @Test fun aProductWithOutputSendsItsExcessToThePartStock() {
        val order = releasedOrder(output = item(Kind.MATERIAL, "Placa pronta", liter))
        val id = UUID.fromString(order.substringAfterLast('/'))
        val stepless = "json_object('name','Sem etapas','perKit',1,'steps',json_array())"
        db.update("update production_order set pieces=json_array_append(pieces,'$',$stepless) where id=?", id)
        report(order, 0, "next")
        val ready = report(order, 1)
        assertEquals(5L, row()["physical"].longValue())
        send("$units/costs/internal-orders/$id/estimate", mapOf("unitCost" to "4", "source" to "Ensaio"))
        val receipts = "$order/finished-receipts"
        send("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 101, "lost" to 0), 409)
        send("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 100, "lost" to 0))
        reverse(order, ready, 409)
    }

    private val plant = PlantId("eduk")

    private fun id(order: String) = UUID.fromString(order.substringAfterLast('/'))

    /** 5 de A·Corte entram na Pintura da OS ao custo da reserva, R$ 4,00, como o Estoque as entrega. */
    private fun receive(order: String, movement: UUID = UUID.randomUUID()) =
        demand.receive(group, plant, id(order), listOf(StockPart(movement, 0, 1, 5, UnitCost.of(BigDecimal("4")))), Actor("t", "E"))

    private fun paint() = read("$units/stock/materials/${paint.id}")

    private fun releases() = paint()["releases"].toList().map { it["orderId"].stringValue() to it["quantity"].stringValue() }

    /**
     * A OS com 0,10 L de tinta por kit no Corte reserva os 10 L; outra fica com falta. Com 5 peças em Pintura, a primeira não
     * corta 5 e devolve 0,5 L, que a outra reserva.
     */
    @Test fun receivingStockPartsReducesTheMaterialReservation() {
        val order = releasedOrder(paintStock = "10", paintPerKit = 0.1)
        val waiting = anotherOrder(withShortage = true)
        val movement = UUID.randomUUID()
        receive(order, movement)
        receive(order, movement)
        assertEquals(listOf(order.substringAfterLast('/') to "0.5"), releases())
        assertEquals("10", paint()["reserved"].stringValue())
        assertEquals("9.5", read(waiting)["shortages"].single()["quantity"].stringValue())
        val steps = read("$order/execution")["pieces"].single()["steps"]
        assertEquals(listOf("95", "5"), listOf(steps[0]["available"].stringValue(), steps[1]["available"].stringValue()))
        assertEquals("5", steps[1]["fromStock"].stringValue())
    }

    /** A OS que já baixou os 10 L reservados e mais 2 (estoque negativo) não tem o que devolver: a reserva não fica negativa. */
    @Test fun reductionNeverGoesBelowWhatIsLeft() {
        val order = releasedOrder(paintStock = "10", paintPerKit = 0.1)
        val used = listOf(mapOf("materialId" to paint.id, "quantity" to "12"))
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 50, "consumption" to used))
        receive(order)
        assertEquals(emptyList<Any>(), releases())
        assertEquals(listOf("0", "-2"), listOf("reserved", "physical").map { paint()[it].stringValue() })
    }

    /** Das 5 de A·Corte recebidas, a Pintura apontou 98 de 100: o encerramento devolve 2 a A·Corte, pelo custo da reserva. */
    @Test fun closingAnOrderGivesBackUnusedStockParts() {
        val order = releasedOrder()
        receive(order)
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 95))
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 98))
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        val cut = checkNotNull(cut())
        assertEquals(listOf("2", "2", "4.00"), listOf("physical", "free", "averageCost").map { cut[it].asString() })
        val back = history().single()
        val fields = listOf("kind", "stage", "orderId", "unitCost").map { back[it].asString() }
        assertEquals(listOf("giveBack", "Corte", order.substringAfterLast('/'), "4.00"), fields)
        assertEquals(5, read("$order/consumption")["stockParts"]["quantity"].intValue())
    }
}
