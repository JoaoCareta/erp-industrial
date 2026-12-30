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
import erp.stock.api.production.PartDemand
import erp.stock.api.production.StockPart
import erp.stock.application.StockPartsAllocated
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/**
 * O excedente enviado ao estoque de peças e a reserva automática (Decisões 2, 5, 7 e 14 do plano do estoque de peças): o kit
 * leva 1 peça A, que corta (2 min, 2 L de tinta a R$ 1,00) e pinta (1 min); o Corte custa R$ 60,00/h e a Pintura R$ 30,00/h.
 * A reserva automática da entrada roda depois do commit: cada teste abre um grupo e uma fábrica só seus e grava de verdade,
 * como o [CommandRacesTest].
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class ExcessStockFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val negative: NegativeStock,
    val partSheets: PartSheetService,
    val db: JdbcTemplate,
    val demand: PartDemand,
    transactions: PlatformTransactionManager,
) {
    private val transaction = TransactionTemplate(transactions)
    private val account = UUID.randomUUID()
    private val groupId = "excess-group-$account"
    private val plantId = "excess-plant-$account"
    private val group = GroupId(groupId)
    private val plant = PlantId(plantId)
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(issuer) }
    private val units = "/api/units/$plantId"
    private val code = UUID.randomUUID().toString().take(8)

    @BeforeEach fun factory() {
        db.createGroup(groupId)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plantId, groupId, plantId)
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", account, groupId, issuer, "$account", "Teste")
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", groupId, account)
        for (stage in listOf(
            "Corte",
            "Dobra",
            "Pintura",
        )) {
            db.update("insert into sector(plant_id,id,name) values(?,?,?)", plantId, stage, stage)
        }
    }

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
        published(paintStock, output, paintPerKit)
        return anotherOrder()
    }

    /** O kit publicado, com preço, taxas e [paintStock] L de tinta (nulo, a tinta nunca teve inventário), sem OS. */
    private fun published(paintStock: String? = "300", output: Item? = null, paintPerKit: Any = 2) {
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
        publish(product, steps, output)
        send("$units/purchases/prices/${paint.id}", mapOf("unitId" to paint.value.unitId, "unitPrice" to "1"))
        send("$units/costs/stage-rates", mapOf("Corte" to "60", "Pintura" to "30"))
        paintStock ?: return
        send("$units/stock/materials/${paint.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to paintStock))
    }

    /** Publica o [owner] com 1 peça A por kit, que passa pelas [steps]. */
    private fun publish(owner: Item, steps: List<Map<String, Any>>, output: Item? = null) {
        val piece = mapOf("partId" to part.id, "quantity" to 1, "steps" to steps)
        val produced = output?.let { mapOf("materialId" to it.id, "unitId" to liter.id) }
        val sheet = mapOf("pieces" to listOf(piece), "materials" to emptyList<Any>(), "output" to produced).filterValues { it != null }
        val draft = send("$units/products/${owner.id}/drafts", sheet, post = true)["id"].stringValue()
        send("$units/products/${owner.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true)
    }

    /** Outra OS de 100 kits do [owner] publicado, liberada; [withShortage] libera mesmo com falta. */
    private fun anotherOrder(withShortage: Boolean = false, owner: Item = product): String {
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to owner.id, "version" to 1, "quantity" to 100))
        send("$order/release", mapOf("withShortage" to withShortage))
        return order
    }

    private fun report(order: String, step: Int, excessTo: String? = null, key: UUID = UUID.randomUUID(), status: Int = 200): UUID {
        val body = mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to 100, "excess" to 5, "excessTo" to excessTo, TOOK)
        send("$order/reports/$key", body.filterValues { it != null }, status)
        return key
    }

    private fun reverse(order: String, report: UUID, status: Int = 200) =
        send("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report), status)

    private fun move(
        kind: String,
        stage: String? = null,
        quantity: Int = 5,
        origin: UUID? = null,
        of: Item = part,
        status: Int = 200,
    ): UUID {
        val key = UUID.randomUUID()
        val body = mapOf("kind" to kind, "quantity" to quantity, "reason" to "Contagem", "stage" to stage, "origin" to origin)
        send("$parts/${of.id}/movements/$key", body.filterValues { it != null }, status)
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
        // Decisão 15: o histórico de apontamentos da fábrica mostra o excedente e o destino dele.
        val reported = read("$units/production-orders/reports").single()
        assertEquals(listOf("5", "stock"), listOf("excess", "excessTo").map { reported[it].asString() })
        assertNull(reported["excessLost"])
    }

    /**
     * Revisão da Task 9 (I1): 105 boas e 3 perdidas no corte de 100. As boas completam o lote: lote 100, excedente 5 e 3 perdidas
     * do excedente, cuja tinta conta (108 × 2 L). A OS recebe os 100 kits e nada falta; o excedente pronto vai ao estoque.
     */
    @Test fun aCutLossWithExcessKeepsTheLotWhole() {
        val order = releasedOrder()
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0, "excessTo" to "next", TOOK)
        val lotLoss = cut + mapOf("quantity" to 97, "lost" to 3, "excess" to 8)
        val refused = send("$order/reports/${UUID.randomUUID()}", lotLoss, 409)
        assertEquals("As peças boas completam o lote antes do excedente.", refused["error"].stringValue())
        send("$order/reports/${UUID.randomUUID()}", cut + mapOf("quantity" to 100, "excess" to 5, "excessLost" to 3))
        assertEquals("84", read("$units/stock/materials/${paint.id}")["physical"].stringValue())
        report(order, 1)
        val balance = send("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 100))
        assertEquals(listOf(100L, 0L), listOf(balance["received"].longValue(), balance["remaining"].longValue()))
        assertEquals(1, history().count { it["kind"].stringValue() == "excess" })
    }

    /**
     * Na última etapa o excedente entra pronto, uma vez: 100 do lote (concluídas) + 5 do movimento, a R$ 4,50, todas produzidas
     * nas OS. A conferência baixa as peças dos kits que o roteiro da OS montou ("Usadas na montagem"): depois dos 100 kits, só o
     * excedente fica livre para montar (defeito do manual: as 100 do lote contavam de novo na capacidade).
     */
    @Test fun excessAtTheLastStepEntersAsReadyOnce() {
        val order = releasedOrder()
        report(order, 0, "next")
        report(order, 1)
        val ready = row()
        assertEquals(listOf(105L, "4.50"), listOf(ready["physical"].longValue(), ready["averageCost"].stringValue()))
        assertEquals(105L, read("$parts/${part.id}")["produced"].longValue())
        assertEquals(null, cut())
        val capacity = "$units/planning/products/${product.id}/versions/1/capacity"
        assertEquals(105L, read(capacity)["parts"].single()["ready"].longValue())
        val fields = listOf("produced", "adjusted", "assembled", "physical", "free")
        fun detail() = read("$parts/${part.id}").let { detail -> fields.map { detail[it].longValue() } }
        send("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 40))
        assertEquals(listOf(105L, 0L, 40L, 65L, 5L), detail())
        send("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 60))
        assertEquals(listOf(105L, 0L, 100L, 5L, 5L), detail())
        assertEquals(5L, read(capacity)["parts"].single()["ready"].longValue())
    }

    /** A tinta reservada são 200 L; o corte do excedente leva 210 L: o apontamento passa e o estoque fica negativo com alerta. */
    @Test fun excessBeyondTheReservationLeavesTheMaterialNegative() {
        val order = releasedOrder(paintStock = "200")
        report(order, 0, "stock")
        assertEquals("-10", read("$units/stock/materials/${paint.id}")["physical"].stringValue())
        val alert = negative.alerts(plant).single { it.materialId == paint.id }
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
        assertEquals("O excedente deste apontamento já saiu do estoque.", refused["error"].stringValue())
        assertEquals(0L, checkNotNull(cut())["physical"].longValue())
        assertEquals(null, read("$order/execution")["reports"].single()["reversed"])
        move("reversal", "Corte", origin = loss)
        reverse(order, cutReport)
        assertEquals(0L, checkNotNull(cut())["physical"].longValue())
        val undone = history().first()
        assertEquals(listOf("reversal", order.substringAfterLast('/')), listOf("kind", "orderId").map { undone[it].stringValue() })
    }

    /** 100 que a OS guarda + 5 prontas: com 4 livres o estorno é recusado; com 5, aceito, e a pronta volta a zero. */
    @Test fun reversingTheLastStepCountsReadyOnce() {
        val order = releasedOrder()
        report(order, 0, "next")
        val last = report(order, 1)
        move("reserve", quantity = 1)
        assertEquals("As peças deste apontamento já seguiram no roteiro.", reverse(order, last, 409)["error"].stringValue())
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
        assertEquals("Destino do excedente inválido.", refused["error"].stringValue())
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
        partSheets.publish(group, sheeted.id, draft.id, draft.revision, Actor("teste", "Engenharia"), plant)
        val pieces = mapOf("pieces" to listOf(mapOf("partId" to sheeted.id, "quantity" to 2)), "materials" to emptyList<Any>())
        val kitDraft = send("$units/products/${kit.id}/drafts", pieces, post = true)["id"].stringValue()
        send("$units/products/${kit.id}/drafts/$kitDraft/publication", mapOf("revision" to 1), post = true)
        send("$units/purchases/prices/${paint.id}", mapOf("unitId" to paint.value.unitId, "unitPrice" to "1"))
        send("$units/costs/stage-rates", mapOf("Corte" to "60"))
        send("$units/stock/materials/${paint.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to "300"))
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to kit.id, "version" to 1, "quantity" to 100))
        send("$order/release")
        val body = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 200, "excess" to 5, "excessTo" to "stock", TOOK)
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

    /**
     * Dia na fábrica, R1-07 (decisão de 11/12): o serviço reconhecido do terceiro entra no custo apurado do intermediário. O Corte
     * de 10 (20 L de tinta a R$ 1,00 e 20 min a R$ 60,00/h) custa R$ 40,00; a Pintura vai a um terceiro, 4 peças a R$ 2,50, que
     * devolve 3 e perde 1: R$ 7,50 de serviço, que a tela lê à parte, e o encerramento grava R$ 47,50.
     */
    @Test fun thePartnerServiceEntersTheIntermediateCost() {
        val order = releasedOrder(output = item(Kind.MATERIAL, "Placa pronta", liter))
        val orderId = id(order)
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 10, TOOK))
        val lot = "$units/outsourcing/${UUID.randomUUID()}"
        val day = "2026-12-11"
        val dispatch = mapOf("orderId" to orderId, "pieceIndex" to 0, "stepIndex" to 1, "quantity" to 4, "date" to day)
        send(lot, dispatch + mapOf("partner" to "Pintura", "unitPrice" to "2.50"))
        send("$lot/returns/${UUID.randomUUID()}", mapOf("date" to day, "returned" to 3, "lost" to 1, "note" to "Pintadas"))
        val estimate = read("$order/closure-cost")
        assertEquals(listOf("47.50", "7.50"), listOf(estimate["total"].stringValue(), estimate["service"].stringValue()))
        send("$units/costs/internal-orders/$orderId/estimate", mapOf("unitCost" to "4", "source" to "Ensaio"))
        send("$order/closure", mapOf("reason" to "Lote pintado"))
        assertEquals("47.50", read("$units/costs/internal-orders/$orderId")["finalTotal"].stringValue())
    }

    private fun id(order: String) = UUID.fromString(order.substringAfterLast('/'))

    /** 5 de A·Corte entram na Pintura da OS ao custo da reserva, R$ 4,00, como o Estoque as entrega. */
    private fun receive(order: String, movement: UUID = UUID.randomUUID()) = transaction.executeWithoutResult {
        demand.receive(
            group,
            plant,
            mapOf(id(order) to listOf(StockPart(movement, 0, 1, 5, UnitCost.of(BigDecimal("4"))))),
            Actor("t", "E"),
        )
    }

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
        assertEquals(read(order)["number"].longValue(), paint()["releases"].single()["number"].longValue())
        assertEquals("10", paint()["reserved"].stringValue())
        assertEquals("9.5", read("$order/execution")["materials"].single()["remaining"].stringValue())
        assertEquals("9.5", read(waiting)["shortages"].single()["quantity"].stringValue())
        val steps = read("$order/execution")["pieces"].single()["steps"]
        assertEquals(listOf("95", "5"), listOf(steps[0]["available"].stringValue(), steps[1]["available"].stringValue()))
        assertEquals("5", steps[1]["fromStock"].stringValue())
        // As 5 não passam pelo Corte: a tela as desconta do pedido (pedido do cliente, 22/12).
        assertEquals(listOf("5", "0"), listOf(steps[0], steps[1]).map { it["coveredByStock"].stringValue() })
    }

    /**
     * A OS que já baixou os 10 L reservados e mais 2 (estoque negativo) não tem reserva a devolver: nada volta ao livre e a
     * reserva não fica negativa. Os 0,5 L que as peças poupam entram reservados e devolvidos, como na liberação, e ficam fora
     * das reservas liberadas, porque nunca estiveram no livre.
     */
    @Test fun reductionNeverGoesBelowWhatIsLeft() {
        val order = releasedOrder(paintStock = "10", paintPerKit = 0.1)
        val used = listOf(mapOf("materialId" to paint.id, "quantity" to "12"))
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 50, "consumption" to used, TOOK)
        send("$order/reports/${UUID.randomUUID()}", cut)
        receive(order)
        assertEquals(emptyList<Any>(), releases())
        assertEquals(listOf("0", "-2", "-2"), listOf("reserved", "physical", "available").map { paint()[it].stringValue() })
    }

    /**
     * A OS-0016 do manual: liberada com 5 L dos 200 que precisa, recebe 5 A·Corte, que poupam 10 L. Devolve ao livre os 5 que
     * tinha, e os outros 5 que as peças poupam entram reservados e devolvidos, como na liberação, sem contar como reserva
     * liberada: a falta cai para os 190 L das 95 que ela ainda corta, e a entrada de 500 L reserva só esses 190, sem prender
     * material que nenhum corte vai usar.
     */
    @Test fun stockPartsBeyondAShortReservationNeverComeBackAsShortage() {
        published(paintStock = "5")
        val order = anotherOrder(withShortage = true)
        receive(order)
        assertEquals(listOf(key(order) to "5"), releases())
        assertEquals("190", read(order)["shortages"].single()["quantity"].stringValue())
        // O que as peças poupam além da reserva nunca foi reservado: a reserva inicial segue os 5 L.
        assertEquals("5", read("$order/execution")["materials"].single()["initial"].stringValue())
        send("$units/stock/materials/${paint.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to "500"))
        assertNull(read(order)["shortages"])
        assertEquals("190", paint()["reserved"].stringValue())
        assertEquals("190", read("$order/execution")["materials"].single()["remaining"].stringValue())
    }

    /**
     * A OS-0022 do manual: liberada com 100 dos 200 L de tinta, corta os 100 kits e baixa os 200 L, 100 além do livre (estoque
     * negativo). A falta acaba ali, e a entrada de 500 L fica livre, sem reservar à OS o que ela já gastou. O estorno do corte
     * devolve a baixa: a falta volta e o livre a cobre na hora.
     */
    @Test fun consumptionBeyondTheFreeStockEndsTheShortage() {
        published(paintStock = "100")
        val order = anotherOrder(withShortage = true)
        assertEquals("100", read(order)["shortages"].single()["quantity"].stringValue())
        val cutting = UUID.randomUUID()
        send("$order/reports/$cutting", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 100, TOOK))
        assertEquals(listOf("0", "-100"), listOf("reserved", "physical").map { paint()[it].stringValue() })
        assertNull(read(order)["shortages"])
        send("$units/stock/materials/${paint.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to "500"))
        assertEquals(listOf("0", "400"), listOf("reserved", "available").map { paint()[it].stringValue() })
        reverse(order, cutting)
        assertEquals(listOf("200", "600"), listOf("reserved", "physical").map { paint()[it].stringValue() })
        assertNull(read(order)["shortages"])
    }

    /** Das 5 de A·Corte recebidas, a Pintura apontou 98 de 100: o encerramento devolve 2 a A·Corte, pelo custo da reserva. */
    @Test fun closingAnOrderGivesBackUnusedStockParts() {
        val order = releasedOrder()
        receive(order)
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 95, TOOK))
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 98, TOOK))
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        val cut = checkNotNull(cut())
        assertEquals(listOf("2", "2", "4.00"), listOf("physical", "free", "averageCost").map { cut[it].asString() })
        val back = history().single { it["kind"].stringValue() == "giveBack" }
        val fields = listOf("kind", "stage", "orderId", "unitCost").map { back[it].asString() }
        assertEquals(listOf("giveBack", "Corte", order.substringAfterLast('/'), "4.00"), fields)
        // A2-26 (2): as 98 pintadas sem kit sobram do lote e entram na pronta como "Sobra da OS", uma vez só.
        assertEquals(listOf(98), history().filter { it["kind"].stringValue() == "leftover" }.map { it["quantity"].intValue() })
        assertEquals(5, read("$order/consumption")["stockParts"]["quantity"].intValue())
    }

    /**
     * A OS antiga, sem a peça cadastrada nela, põe o excedente no estoque, tira-o no estorno e, ao encerrar, devolve as 2 que não
     * pintou e deixa a sobra das 98, na peça da ficha publicada.
     */
    @Test fun anOldOrderMovesThePartsOfItsPublishedSheet() {
        val order = releasedOrder()
        receive(order)
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where id=?", id(order))
        val lot = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 95, TOOK)
        val cutReport = UUID.randomUUID()
        send("$order/reports/$cutReport", lot + mapOf("excess" to 5, "excessTo" to "stock"))
        assertEquals(5L, checkNotNull(cut())["physical"].longValue())
        reverse(order, cutReport)
        assertEquals(0L, checkNotNull(cut())["physical"].longValue())
        cut(order, 95)
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 98, TOOK))
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        val closed = history().filter { it["kind"].stringValue() in setOf("giveBack", "leftover") }
        assertEquals(setOf("giveBack" to 2, "leftover" to 98), closed.map { it["kind"].stringValue() to it["quantity"].intValue() }.toSet())
        assertEquals(2L, checkNotNull(cut())["free"].longValue())
        assertEquals(listOf(98L, 0L, 98L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
    }
    private fun key(order: String) = order.substringAfterLast('/')

    /** Aponta [quantity] peças no Corte, sem excedente. */
    private fun cut(order: String, quantity: Int = 100) =
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to quantity, TOOK))

    private fun steps(order: String) = read("$order/execution")["pieces"].single()["steps"]

    /** As peças do estoque de cada etapa da OS; sem nenhuma, o campo não vem. */
    private fun fromStock(order: String) = steps(order).toList().map { it["fromStock"]?.stringValue() ?: "0" }

    /** As reservas automáticas do histórico da peça A: a OS e a quantidade de cada uma. */
    private fun allocated() = history().filter { it["kind"].stringValue() == "allocate" }.map {
        it["orderId"].stringValue() to
            it["quantity"].intValue()
    }

    /**
     * A OS-1 (liberada antes, Corte sem apontar) e a OS-2 precisam de A; as 5 de A·Corte que a OS-3 manda ao estoque vão para a
     * OS-1, que corta 5 a menos e devolve ao livre os 10 L de tinta delas.
     */
    @Test fun entryIsReservedForTheOldestReleasedOrderThatStillNeedsIt(events: ApplicationEvents) {
        val first = releasedOrder(paintStock = "1000")
        anotherOrder()
        report(anotherOrder(), 0, "stock")
        assertEquals(listOf("0", "5"), fromStock(first))
        assertEquals("95", steps(first)[0]["available"].stringValue())
        assertEquals(listOf(key(first) to "10"), releases())
        assertEquals(0L, checkNotNull(cut())["free"].longValue())
        assertEquals(listOf(key(first) to 5), allocated())
        val allocation = history().single { it["kind"].stringValue() == "allocate" }
        assertEquals(read(first)["number"].longValue(), allocation["orderNumber"].longValue())
        val given = events.stream(StockPartsAllocated::class.java).toList()
        assertEquals(listOf(UUID.fromString(key(first))), given.map { it.orderId })
    }

    /** A OS-1 precisa de 3 e a OS-2 de 1: das 5 que entram, 3 e 1 são reservadas e 1 fica livre. */
    @Test fun leftoverAfterTheOldestGoesToTheNextAndTheRestStaysFree() {
        val first = releasedOrder(paintStock = "1000")
        val second = anotherOrder()
        cut(first, 97)
        cut(second, 99)
        report(anotherOrder(), 0, "stock")
        assertEquals(setOf(key(first) to 3, key(second) to 1), allocated().toSet())
        assertEquals(1L, checkNotNull(cut())["free"].longValue())
    }

    /** A OS-1 é de um kit cuja peça A não passa pelo Corte: as 5 de A·Corte vão para a OS-2. */
    @Test fun orderWhoseRouteLacksTheStageIsSkipped() {
        published(paintStock = "1000")
        val other = item(Kind.PRODUCT, "Kit sem corte")
        publish(other, listOf(mapOf("name" to "Dobra"), mapOf("name" to "Pintura")))
        anotherOrder(owner = other)
        val second = anotherOrder()
        report(anotherOrder(), 0, "stock")
        assertEquals(listOf(key(second) to 5), allocated())
    }

    /** A OS-1 já cortou o lote inteiro: nada a trocar, e as 5 vão para a OS-2. */
    @Test fun orderThatAlreadyCutEverythingIsSkipped() {
        val first = releasedOrder(paintStock = "1000")
        cut(first)
        val second = anotherOrder()
        report(anotherOrder(), 0, "stock")
        assertEquals(listOf(key(second) to 5), allocated())
    }

    /** A OS-1 é antiga, sem a peça cadastrada na OS: não recebe, e as 5 vão para a OS-2. */
    @Test fun legacyOrderWithoutPartIdIsSkipped() {
        val first = releasedOrder(paintStock = "1000")
        db.update("update production_order set pieces=json_remove(pieces,'$[0].partId') where id=?", id(first))
        val second = anotherOrder()
        report(anotherOrder(), 0, "stock")
        assertEquals(listOf(key(second) to 5), allocated())
    }

    /** O inventário inicial de 4 A·Corte também é oferecido: a OS liberada recebe as 4. */
    @Test fun manualOpeningIsOfferedToo() {
        val order = releasedOrder()
        move("opening", "Corte", quantity = 4)
        assertEquals(listOf(key(order) to 4), allocated())
        assertEquals(listOf("0", "4"), fromStock(order))
    }

    /**
     * Com 3 A prontas (inventário) e 4 em A·Corte, a OS liberada recebe as 3 prontas e as 4 na Pintura, e reserva só a tinta
     * das 93 que corta: 186 L. As prontas continuam no físico pronto, reservadas para a OS (A2-26), e não são oferecidas de novo.
     */
    @Test fun releaseTakesFreeStockMostAdvancedFirst() {
        published(paintStock = "1000")
        move("opening", quantity = 3)
        move("opening", "Corte", quantity = 4)
        val order = anotherOrder()
        assertEquals(listOf("0", "4"), fromStock(order))
        assertEquals(7, read("$order/consumption")["stockParts"]["quantity"].intValue())
        assertEquals("186", paint()["reserved"].stringValue())
        assertEquals(setOf(key(order) to 3, key(order) to 4), allocated().toSet())
        assertEquals(listOf(3L, 3L, 0L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
        assertEquals(0L, checkNotNull(cut())["free"].longValue())
        assertEquals(listOf("0", "0"), fromStock(anotherOrder()))
    }

    /**
     * Com 100 L de tinta e 4 A·Corte livres, a OS libera com falta: recebe as 4, reserva 100 L e falta 92 L (os 192 das 96 que
     * corta). Os 8 L que as peças poupam entram reservados e devolvidos, fora das reservas liberadas (a OS-0021 do manual), e
     * a entrada de 500 L cobre só os 92.
     */
    @Test fun releaseWithShortageAndStockPartsShowsTheNetShortage() {
        published(paintStock = "100")
        move("opening", "Corte", quantity = 4)
        val order = anotherOrder(withShortage = true)
        assertEquals("92", read(order)["shortages"].single()["quantity"].stringValue())
        assertEquals(emptyList<Any>(), releases())
        send("$units/stock/materials/${paint.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to liter.id, "quantity" to "500"))
        assertNull(read(order)["shortages"])
        assertEquals("192", paint()["reserved"].stringValue())
    }

    /**
     * A prévia da liberação faz a conta da liberação, sem reservar nada: com 100 L de tinta e 4 A·Corte livres, a Nova OS e a
     * OS em rascunho mostram a falta dos 92 L que as 96 cortadas pedem, não a dos 100 da OS inteira (a OS-0029 do manual); o
     * necessário continua o da OS inteira, ao lado dos 8 L que as 4 peças poupam. A liberação dá a mesma falta; liberada, a OS
     * não recebe peças de novo, e o aviso dela volta ao necessário inteiro diante do livre, sem poupado.
     */
    @Test fun releasePreviewCountsTheStockPartsTheOrderWouldReceive() {
        published(paintStock = "100")
        move("opening", "Corte", quantity = 4)
        val before = read("$units/production-orders/materials?productId=${product.id}&version=1&quantity=100").single()
        val order = "$units/production-orders/${UUID.randomUUID()}"
        send(order, mapOf("productId" to product.id, "version" to 1, "quantity" to 100))
        val shown = listOf("required", "spared", "available", "shortage")
        assertEquals(listOf("200", "8", "100", "92"), shown.map { before[it].stringValue() })
        assertEquals(before, read("$order/materials").single())
        assertEquals(emptyList<Any>(), allocated())
        send("$order/release", mapOf("withShortage" to true))
        assertEquals("92", read(order)["shortages"].single()["quantity"].stringValue())
        val after = read("$order/materials").single()
        assertEquals(listOf("200", "0", "0", "200"), shown.map { after[it].stringValue() })
    }

    /** A OS-1 concluiu as 100 A do lote (pronta 100, sem movimento): liberar a OS-2 não toma nenhuma. */
    @Test fun releaseNeverTakesPartsAnotherOrderCompleted() {
        val first = releasedOrder(paintStock = "1000")
        cut(first)
        send("$first/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 100, TOOK))
        val second = anotherOrder()
        assertEquals(0L, row()["free"].longValue())
        assertEquals(emptyList<Any>(), allocated())
        assertEquals(listOf("0", "0"), fromStock(second))
    }

    /**
     * Achados 14 e 15 do manual: com 2 A do inventário presas na reserva manual, a OS-1 conclui o lote com 5 de excedente ao
     * estoque e estorna. As 2 já reservadas não vão para a OS-2, que ficaria com as peças da OS-1 e deixaria a peça negativa;
     * sem nada depois deles, os apontamentos da OS-1 se estornam até o primeiro.
     */
    @Test fun partsHeldByAManualReservationAreNotGivenToAnOrder() {
        published(paintStock = "1000")
        move("opening", quantity = 2)
        move("reserve", quantity = 2)
        val first = anotherOrder()
        fun paint(excess: Int) = UUID.randomUUID().also { key ->
            val sent = if (excess > 0) mapOf("excess" to excess, "excessTo" to "stock") else emptyMap()
            send("$first/reports/$key", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 100, TOOK) + sent)
        }
        val cut = report(first, 0, "next")
        reverse(first, paint(excess = 5))
        val painted = paint(excess = 0)
        anotherOrder()
        assertEquals(emptyList<Any>(), allocated())
        assertEquals(listOf(102L, 102L, 0L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
        reverse(first, painted)
        reverse(first, cut)
        assertEquals(listOf(2L, 2L, 0L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
    }

    /**
     * Achado 12 do manual: a tinta que as 100 prontas do estoque pouparam nunca foi reservada. A reserva inicial da OS é zero, e
     * nada aparece como devolvido no encerramento; com 4 em A·Corte, ela é a dos 96 kits que a OS seguinte corta.
     */
    @Test fun whatStockPartsSpareIsNotInTheInitialReservation() {
        fun initial(order: String) = read("$order/execution")["materials"].single()["initial"].stringValue()
        published(paintStock = "1000")
        move("opening", quantity = 100)
        assertEquals("0", initial(anotherOrder()))
        move("opening", "Corte", quantity = 4)
        assertEquals("192", initial(anotherOrder()))
        assertEquals("200", initial(anotherOrder()))
    }

    /** O mesmo achado 12 com a tinta sem inventário: sem conta no Estoque não há linha de reserva, e a reserva inicial é zero. */
    @Test fun whatStockPartsSpareOfAMaterialWithoutInventoryIsNotReservedEither() {
        published(paintStock = null)
        move("opening", quantity = 100)
        assertEquals("0", read("${anotherOrder()}/execution")["materials"].single()["initial"].stringValue())
    }

    /** A OS-1 recebeu 5 de A·Corte e usou 3; o encerramento devolve 2, que a OS-2 recebe. */
    @Test fun closingReoffersReturnedParts() {
        val first = releasedOrder(paintStock = "1000")
        val second = anotherOrder()
        move("opening", "Corte", quantity = 5)
        cut(first, 95)
        send("$first/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 98, TOOK))
        send("$first/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf("0", "2"), fromStock(second))
        assertEquals(0L, checkNotNull(cut())["free"].longValue())
    }

    /**
     * Revisão final C1: as 5 A prontas do inventário vão para a OS liberada, que corta 5 a menos e as conta nos kits; o físico
     * pronto ainda as conta, reservadas para ela (A2-26), e o estorno do inventário é recusado.
     */
    @Test fun readyOpeningGivenToAnOrderIsNotReversed() {
        published(paintStock = "1000")
        val opening = move("opening", quantity = 5)
        // Revalidação R3C: o histórico diz se o lançamento ainda se estorna; dado à OS, não se estorna mais.
        assertEquals(true, history().single { it["id"].stringValue() == opening.toString() }["reversible"].booleanValue())
        val order = anotherOrder()
        assertEquals(listOf(key(order) to 5), allocated())
        assertEquals(false, history().single { it["id"].stringValue() == opening.toString() }["reversible"].booleanValue())
        val refusal = send("$parts/${part.id}/movements/${UUID.randomUUID()}", reversalOf(opening), 409)
        assertEquals("As peças deste lançamento já foram reservadas para uma OS.", refusal["error"].stringValue())
        assertEquals(listOf(5L, 5L, 0L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
    }

    /**
     * A2-26 e decisão de 30/12/2026: as 5 A prontas que a OS recebeu do estoque e as 95 que ela pintou ficam reservadas
     * para ela, no Estoque e na capacidade do Planejamento, até os kits dela as levarem; o encerramento devolve ao livre as que
     * sobraram, e a "Sobra da OS" (A2-26 (2), decisão de 11/12) as devolve à oferta da reserva automática.
     */
    @Test fun readyPartsGivenToAnOrderStayReservedUntilItsKitsTakeThem() {
        published(paintStock = "1000")
        move("opening", quantity = 5)
        val order = anotherOrder()
        val capacity = "$units/planning/products/${product.id}/versions/1/capacity"
        fun balance() = listOf("physical", "reserved", "free").map { row()[it].longValue() } + read(capacity)["kits"].longValue()
        assertEquals(listOf(5L, 5L, 0L, 0L), balance())
        cut(order, 95)
        send("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 95, TOOK))
        assertEquals(listOf(100L, 100L, 0L, 0L), balance())
        send("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 97))
        assertEquals(listOf(3L, 3L, 0L, 0L), balance())
        send("$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(3L, 0L, 3L, 3L), balance())
        assertEquals(3L, read("$parts/${part.id}")["offered"].longValue())
    }

    /**
     * A2-26 (2), decisão de 11/12: a OS-1 concluiu as 100 A do lote e conferiu 97 kits. Enquanto ela está aberta, as 3 que
     * sobraram ficam com ela: a OS-2 liberada não as recebe e a reserva automática não as oferece. O encerramento da OS-1 lança
     * a "Sobra da OS" de 3, e a reserva automática as dá à OS-2. Não há estorno do encerramento que desfaça a sobra.
     */
    @Test fun aClosedOrdersLeftoverGoesToTheNextOrder() {
        val first = releasedOrder(paintStock = "1000")
        cut(first)
        send("$first/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 100, TOOK))
        send("$first/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 97))
        val second = anotherOrder()
        assertEquals(emptyList<Any>(), allocated())
        assertEquals(listOf(0L, 0L), listOf("free", "offered").map { read("$parts/${part.id}")[it].longValue() })
        send("$first/closure", mapOf("reason" to "Lote encerrado"))
        val leftover = history().single { it["kind"].stringValue() == "leftover" }
        assertEquals(listOf(key(first), "3", "0"), listOf("orderId", "quantity", "physical").map { leftover[it].asString() })
        assertEquals(listOf(key(second) to 3), allocated())
        assertEquals(listOf(3L, 3L, 0L), listOf("physical", "reserved", "free").map { row()[it].longValue() })
    }

    /** Revisão final C1: o excedente pronto da última etapa da OS-1 vai para a OS-2; o estorno do apontamento é recusado. */
    @Test fun readyExcessGivenToAnOrderIsNotReversed() {
        val first = releasedOrder(paintStock = "1000")
        val second = anotherOrder()
        report(first, 0, "next")
        val last = report(first, 1)
        assertEquals(listOf(key(second) to 5), allocated())
        assertEquals("As peças deste lançamento já foram reservadas para uma OS.", reverse(first, last, 409)["error"].stringValue())
        assertEquals(105L, row()["physical"].longValue())
    }

    private fun reversalOf(origin: UUID) = mapOf("kind" to "reversal", "quantity" to 5, "reason" to "Engano", "origin" to origin)

    /**
     * Revisão final C2: a liberação confere o livre de cada peça na etapa dela. A e B no Corte, com livres diferentes, em duas
     * liberações com os livres trocados: em qualquer ordem das peças, a conferência pela peça errada recusaria uma delas.
     */
    @Test fun releaseChecksEachPartAtItsOwnStage() {
        val wheel = item(Kind.PART, "Peça B")
        val pair = item(Kind.PRODUCT, "Par")
        val route = listOf(mapOf("name" to "Corte"), mapOf("name" to "Pintura"))
        val pieces = listOf(part, wheel).map { mapOf("partId" to it.id, "quantity" to 1, "steps" to route) }
        val draft = send("$units/products/${pair.id}/drafts", mapOf("pieces" to pieces, "materials" to emptyList<Any>()), post = true)
        send("$units/products/${pair.id}/drafts/${draft["id"].stringValue()}/publication", mapOf("revision" to 1), post = true)
        fun release(): String {
            val order = "$units/production-orders/${UUID.randomUUID()}"
            send(order, mapOf("productId" to pair.id, "version" to 1, "quantity" to 3))
            send("$order/release", mapOf("withShortage" to false))
            return order
        }
        fun free(of: Item) = read(parts).single { it["partId"].stringValue() == of.id.toString() }["stages"]
            .single { it["stage"].stringValue() == "Corte" }["free"].longValue()
        move("opening", "Corte", quantity = 1)
        move("opening", "Corte", quantity = 5, of = wheel)
        release()
        assertEquals(listOf(0L, 2L), listOf(free(part), free(wheel)))
        send("$parts/${part.id}/adjustments/${UUID.randomUUID()}", mapOf("stage" to "Corte", "current" to 0, "target" to 5), 204)
        assertEquals(3L, free(part))
        release()
        assertEquals(listOf(0L, 0L), listOf(free(part), free(wheel)))
    }

    /**
     * Revisão final I1: A·Dobra (5) é etapa do meio no Kit (Corte, Dobra, Pintura), mas a última no Kit curto (Corte, Dobra). A
     * OS do curto não a recebe como pronta: as peças ficam em A·Dobra, que não é o saldo pronto da separação.
     */
    @Test fun aStageThatEndsTheDestinationRouteIsNotOfferedAsReady() {
        publish(product, listOf(mapOf("name" to "Corte"), mapOf("name" to "Dobra"), mapOf("name" to "Pintura")))
        val short = item(Kind.PRODUCT, "Kit curto")
        publish(short, listOf(mapOf("name" to "Corte"), mapOf("name" to "Dobra")))
        move("opening", "Dobra", quantity = 5)
        anotherOrder(owner = short)
        assertEquals(emptyList<Any>(), allocated())
        assertEquals(5L, row()["stages"].single { it["stage"].stringValue() == "Dobra" }["free"].longValue())
    }
}
