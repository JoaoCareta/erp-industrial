package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.PartnerStep
import erp.production.api.PieceInput
import erp.production.api.StageReport
import erp.production.domain.MaterialUse
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.production.domain.StockParts
import erp.shared.kernel.Money
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.UnitCost
import erp.stock.api.Separation
import erp.stock.api.StageTarget
import erp.stock.api.StockNeed
import erp.stock.api.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/**
 * Peças do estoque na OS (Decisões 3, 4, 8 e 9 do plano do estoque de peças): a OS de 100 Painéis (1 por kit) corta, dobra e
 * pinta. As peças recebidas na etapa k não passam pelas anteriores: a primeira etapa corta menos e a etapa k recebe mais.
 */
@Tag("unit")
class StockPartsRulesTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val part = UUID.randomUUID()
    private val panel = OrderPiece("Painel", 1, listOf(RouteStep("Corte"), RouteStep("Dobra"), RouteStep("Pintura")), part)
    private val order =
        ProductionOrder(UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel", 1, 100, now, now, listOf(panel), emptyList())

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun stock(step: Int, quantity: Int, cost: String? = "4") =
        StockPart(UUID.randomUUID(), 0, step, quantity, cost?.let { UnitCost.of(it.toBigDecimal()) })

    private fun report(step: Int, done: Int, lost: Int = 0) = StageReport(UUID.randomUUID(), 0, step, done, emptyList(), "Ana", now, lost)

    private fun steps(on: ProductionOrder, reports: List<StageReport> = emptyList()) =
        RoutingProgress.of(on.inWork(), reports).pieces.single().steps

    @Test fun stockPartsCutLessAndJoinTheNextStep() {
        val received = order.copy(stockParts = listOf(stock(1, 5)))
        val before = steps(received)
        assertEquals(listOf(q("95"), q("5")), before.take(2).map { it.available })
        assertEquals(listOf(Quantity.ZERO, q("5"), Quantity.ZERO), before.map { it.fromStock })
        // Só as etapas antes da entrada deixam de fazer as 5: a tela as desconta do pedido (pedido do cliente, 22/12).
        assertEquals(listOf(q("5"), Quantity.ZERO, Quantity.ZERO), before.map { it.coveredByStock })
        assertEquals(q("100"), steps(received, listOf(report(0, 95)))[1].available)
    }

    @Test fun readyStockCountsInKitsButNotInCompletedParts() {
        val received = order.copy(stockParts = listOf(stock(3, 5)))
        val reports = listOf(report(0, 95), report(1, 95), report(2, 95))
        assertEquals(100L, RoutingProgress.finished(received.inWork(), reports))
        assertEquals(5L, RoutingProgress.finished(received.inWork(), emptyList()))
        val progress = mapOf(received.id to listOf(StepTotal(received.id, 0, 2, 95)))
        assertEquals(mapOf(part to 95L), ProductionOrder.completedParts(listOf(received), progress) { emptyList() })
        assertEquals(q("95"), steps(received, reports).last().completed)
    }

    /**
     * A2-26, R2-07 e decisão de 30/12/2026: as 95 que a OS aberta concluiu e as 5 prontas que recebeu do estoque ficam com ela
     * até os kits do roteiro as levarem ou a separação dela tirá-las da OS (as que ela gravou); a peça parada numa etapa não
     * conta, e a OS encerrada não guarda nada.
     */
    @Test fun anOpenOrderHoldsTheReadyPartsItsKitsHaveNotTaken() {
        val received = order.copy(stockParts = listOf(stock(3, 5), stock(1, 4)))
        val progress = mapOf(received.id to listOf(StepTotal(received.id, 0, 2, 95)))
        fun held(on: ProductionOrder, kits: Long, separated: List<Separation> = emptyList()) =
            ProductionOrder.heldParts(listOf(on.inWork(separated)), progress, mapOf(on.id to kits)) { emptyList() }[on.id]
        assertEquals(mapOf(part to 100L), held(received, 0))
        assertEquals(mapOf(part to 5L), held(received, 95))
        assertEquals(mapOf(part to 3L), held(received, 97))
        assertEquals(mapOf(part to 0L), held(received, 100))
        // A separação aberta de 2 kits e a cancelada que já montou 1 usam 3 das 100; a cancelada sem montar devolve as dela.
        val open = Separation(UUID.randomUUID(), 2, 0, false, held = mapOf(part to 2))
        val separated = listOf(open, Separation(UUID.randomUUID(), 4, 1, true, held = mapOf(part to 4)))
        assertEquals(mapOf(part to 97L), held(received, 0, separated))
        assertEquals(mapOf(part to 95L), held(received, 0, separated + Separation(UUID.randomUUID(), 9, 0, false, held = mapOf(part to 2))))
        // A separação que tirou as peças do livre não leva as que a OS guarda (R2-07).
        assertEquals(mapOf(part to 100L), held(received, 0, listOf(Separation(UUID.randomUUID(), 2, 0, false))))
        assertEquals(mapOf(part to 95L), held(order, 0))
        val untouched = ProductionOrder.heldParts(listOf(order.inWork()), emptyMap(), emptyMap()) { emptyList() }
        assertEquals(mapOf(order.id to emptyMap<UUID, Long>()), untouched)
        assertNull(held(received.copy(closedAt = now), 0))
    }

    /**
     * A2-26 (2), decisão de 11/12: no encerramento, sobram do lote as concluídas na última etapa que os kits do roteiro não
     * levaram e as prontas do estoque que a OS ainda guardava; a separação em aberto, que o encerramento cancela, não usa nada.
     */
    @Test fun closingLeavesWhatTheKitsDidNotTake() {
        val received = order.copy(stockParts = listOf(stock(3, 5)))
        val progress = mapOf(received.id to listOf(StepTotal(received.id, 0, 2, 95)))
        fun left(on: ProductionOrder, kits: Long, separated: List<Separation> = emptyList()) =
            ProductionOrder.leftoverParts(on.inWork(separated), progress, mapOf(on.id to kits)) { emptyList() }
        assertEquals(mapOf(part to 100L), left(received, 0))
        assertEquals(mapOf(part to 3L), left(received, 97))
        assertEquals(emptyMap<UUID, Long>(), left(received, 100))
        assertEquals(mapOf(part to 5L), left(order, 90))
        assertEquals(mapOf(part to 3L), left(received, 97, listOf(Separation(UUID.randomUUID(), 2, 0, false))))
        assertEquals(mapOf(part to 2L), left(received, 97, listOf(Separation(UUID.randomUUID(), 2, 1, false, held = mapOf(part to 2)))))
    }

    /**
     * Defeito do manual: a conferência baixa as peças dos kits que o roteiro da OS montou, até o que a peça tem na OS (o concluído
     * na última etapa mais as prontas do estoque, que seguem no saldo pronto); o resto fica livre. A peça sem roteiro não entra.
     */
    @Test fun receivedKitsTakeTheOrdersPartsUpToWhatItHas() {
        val box = OrderPiece("Caixa", 1, emptyList(), UUID.randomUUID())
        val received = order.copy(pieces = listOf(panel, box), stockParts = listOf(stock(3, 5)))
        val progress = mapOf(received.id to listOf(StepTotal(received.id, 0, 1, 95), StepTotal(received.id, 0, 2, 90)))
        fun assembled(on: ProductionOrder, kits: Long) =
            ProductionOrder.assembledParts(listOf(on.inWork()), progress, mapOf(on.id to kits)) { emptyList() }
        assertEquals(mapOf(part to 40L), assembled(received, 40))
        assertEquals(mapOf(part to 95L), assembled(received, 100))
        assertEquals(emptyMap<UUID, Long>(), assembled(received, 0))
        assertEquals(mapOf(part to 60L), assembled(received.copy(pieces = listOf(panel.copy(perKit = 2))), 30))
        // Sem apontamento, só as prontas do estoque; cada peça conta só os apontamentos dela, e a de zero por kit não entra.
        assertEquals(
            mapOf(part to 5L),
            ProductionOrder.assembledParts(listOf(received.inWork()), emptyMap(), mapOf(received.id to 40L)) {
                emptyList()
            },
        )
        val lid = UUID.randomUUID()
        val pieces =
            listOf(panel, panel.copy(name = "Tampa", partId = lid), panel.copy(name = "Reserva", perKit = 0, partId = UUID.randomUUID()))
        assertEquals(mapOf(part to 40L, lid to 0L), assembled(received.copy(pieces = pieces), 40))
    }

    /**
     * A2-30, R2-07 e R2-03 (dia na fábrica): com roteiro do produto, o kit que a 1ª etapa dele tomou, concluído ou perdido nela,
     * leva as peças, embalado ou não, conferido ou não; corrigir a conferência para menos não as devolve, nem a separação depois dele. Sem roteiro do produto, o
     * kit se forma na conferência: os conferidos sem os de terceiros e os das separações.
     */
    @Test fun packedKitsTakeTheirPartsWhetherCheckedOrNot() {
        fun routed(received: Int, taken: Long, returned: Long = 0, separations: List<Separation> = emptyList()) =
            ReceiptPolicy.routed(received, returned, separations, taken, sent = 0)
        assertEquals(19L, routed(received = 0, taken = 19))
        assertEquals(19L, routed(received = 8, taken = 19))
        val separated = listOf(Separation(UUID.randomUUID(), 6, 5, false))
        // A2-31: os 6 kits separados passam pelo roteiro do produto; dos 19 que a Montagem tomou, só 13 levam peças da OS.
        assertEquals(13L, routed(received = 0, taken = 19, returned = 2, separations = separated))
        assertEquals(10L, routed(received = 17, taken = 3, returned = 2, separations = separated))
        assertEquals(3L, routed(received = 10, taken = 0, returned = 2, separations = separated))
        assertEquals(0L, routed(received = 4, taken = 0, returned = 2, separations = separated))
        val packing = order.copy(productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        val steps = listOf(StepTotal(order.id, 0, 2, 30), StepTotal(order.id, 1, 0, 25), StepTotal(order.id, 1, 1, 20))
        assertEquals(25L, ReceiptPolicy.taken(packing.inWork(), steps + StepTotal(order.id, 0, 1, 50)))
        assertEquals(0L, ReceiptPolicy.taken(order.inWork(), steps))
        // R2-03: o kit perdido na 1ª etapa do roteiro do produto também levou as peças.
        val withLoss = listOf(StepTotal(order.id, 1, 0, 25, lost = 2), StepTotal(order.id, 1, 1, 20, 3))
        assertEquals(27L, ReceiptPolicy.taken(packing.inWork(), withLoss))
        val progress = mapOf(order.id to steps)
        fun routed(on: ProductionOrder, received: Map<UUID, Int>, progress: Map<UUID, List<StepTotal>>) =
            ReceiptPolicy.routed(listOf(on.inWork()), received, emptyMap(), progress)
        assertEquals(mapOf(order.id to 25L), routed(packing, mapOf(order.id to 10), progress))
        assertEquals(mapOf(order.id to 10L), routed(order, mapOf(order.id to 10), progress))
        assertEquals(mapOf(order.id to 0L), routed(order, emptyMap(), emptyMap()))
    }

    /**
     * R2-07, decisão de 11/12/2026 (opção (b)): as peças dos kits separados que a Montagem tomou sem conferência nem perda saem
     * da reserva da separação para as usadas ([ProductionOrder.separatedParts]), como as do kit mandado ao terceiro.
     */
    @Test fun separatedKitsTheRouteTookUseTheirParts() {
        val packing = order.copy(productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        // A Montagem tomou 5 dos 6 kits separados: 2 conferidos e 1 perdido saíram da separação; 2 ficam abertos, de 1 Painel.
        val separation = Separation(UUID.randomUUID(), 6, 3, false, lost = 1)
        val progress = mapOf(packing.id to listOf(StepTotal(packing.id, 1, 0, 4, lost = 1)))
        fun separated(on: ProductionOrder) = ProductionOrder.separatedParts(listOf(on.inWork(listOf(separation))), progress) { emptyList() }
        assertEquals(mapOf(part to 2L), separated(packing))
        assertEquals(mapOf(separation.id to 2L), SeparatedKits.open(listOf(separation), taken = 5))
        assertEquals(emptyMap<UUID, Long>(), separated(order))
    }

    /**
     * R1-07, decisão de 11/12/2026: os kits mandados a terceiros na remessa por kit (lotes e complementos) levam as peças prontas
     * da OS como os conferidos. Os que voltaram e foram conferidos contam uma vez só, entre os mandados, e os montados com as
     * peças de uma separação saem por ela.
     */
    @Test fun kitsSentToAPartnerTakeTheOrdersPartsLikeCheckedOnes() {
        fun ProductionOrder.sending(kits: Long) = inWork(partner = listOf(PartnerStep(-1, 0, kits, 0, 0, Money.ZERO)))
        fun routed(received: Int, returned: Long, sent: Long) = ReceiptPolicy.routed(
            listOf(order.sending(sent)),
            mapOf(order.id to received),
            mapOf(order.id to returned),
            emptyMap(),
        )[order.id]
        assertEquals(10L, routed(received = 6, returned = 0, sent = 4))
        assertEquals(10L, routed(received = 10, returned = 4, sent = 4))
        assertEquals(4L, routed(received = 0, returned = 0, sent = 4))
        // Dos 5 mandados, os 4 que o terceiro devolveu montados com as peças da separação saem por ela; com roteiro do produto,
        // os mandados somam-se aos que a Montagem tomou.
        val separated = listOf(Separation(UUID.randomUUID(), 6, 5, false))
        assertEquals(1L, ReceiptPolicy.routed(received = 5, returned = 4, separated, taken = 0, sent = 5))
        assertEquals(5L, ReceiptPolicy.routed(received = 3, returned = 2, emptyList(), taken = 3, sent = 2))
        // 95 concluídas e 5 prontas do estoque: 90 kits conferidos deixam 10 de sobra; com 10 kits no terceiro, nada sobra
        // nem fica guardado.
        val received = order.copy(stockParts = listOf(stock(3, 5)))
        val progress = mapOf(received.id to listOf(StepTotal(received.id, 0, 2, 95)))
        fun kits(sent: Long) = ReceiptPolicy.routed(listOf(received.sending(sent)), mapOf(received.id to 90), emptyMap(), progress)
        fun left(sent: Long) = ProductionOrder.leftoverParts(received.sending(sent), progress, kits(sent)) { emptyList() }
        assertEquals(mapOf(part to 10L), left(sent = 0))
        assertEquals(emptyMap<UUID, Long>(), left(sent = 10))
        val held = ProductionOrder.heldParts(listOf(received.sending(10)), progress, kits(10)) { emptyList() }
        assertEquals(mapOf(part to 0L), held[received.id])
    }

    @Test fun needIsTheLotNotYetStarted() {
        assertEquals(100, StockParts.need(order.inWork(), emptyList(), 0))
        assertEquals(40, StockParts.need(order.inWork(), listOf(report(0, 60)), 0))
        assertEquals(40, StockParts.need(order.inWork(), listOf(report(0, 58, lost = 2), report(1, 30)), 0))
        assertEquals(35, StockParts.need(order.copy(stockParts = listOf(stock(2, 5))).inWork(), listOf(report(0, 60)), 0))
        assertEquals(0, StockParts.need(order.inWork(), listOf(report(0, 100)), 0))
        assertEquals(0, StockParts.need(order.copy(pieces = listOf(panel.copy(steps = emptyList()))).inWork(), emptyList(), 0))
        // Antes de qualquer trabalho, a linha da OS basta e dá o mesmo número.
        val stocked = order.copy(stockParts = listOf(stock(2, 5)))
        val stepless = order.copy(pieces = listOf(panel.copy(steps = emptyList())))
        val covered = order.copy(stockParts = listOf(stock(1, 101)))
        for (on in listOf(order, stocked, stepless, covered)) {
            assertEquals(StockParts.need(on.inWork(), emptyList(), 0), StockParts.unstarted(on, 0))
        }
        assertEquals(listOf(100, 95, 0, 0), listOf(order, stocked, stepless, covered).map { StockParts.unstarted(it, 0) })
    }

    @Test fun targetFollowsTheDestinationRoute() {
        val route = panel.steps
        assertNull(StockParts.target(route.filterNot { it.name == "Dobra" }, "Dobra"))
        assertEquals(2, StockParts.target(route, "Dobra"))
        assertEquals(1, StockParts.target(route, "Corte"))
        assertEquals(3, StockParts.target(route, null))
        // Revisão final I1: a peça parada na última etapa da rota destino não é a pronta dela; só a pronta chega ao fim.
        assertNull(StockParts.target(route.take(2), "Dobra"))
        assertNull(StockParts.target(route, route.last().name))
    }

    /**
     * O Lado (2 por kit) de 50 kits corta (placa de 10 peças, 1 placa por corte), pinta (0,20 L de tinta por kit) e monta; a
     * caixa é item direto. 5 peças em Montagem não cortam nem pintam: 0,5 L de tinta e nenhuma placa; 10, 1 placa e 1 L.
     */
    @Test fun materialReleaseIsProportional() {
        val plate = OrderMaterial(UUID.randomUUID(), "Placa", UUID.randomUUID(), "PL", q("0.1"), q("10"))
        val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("0.2"), q("10"))
        val box = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "un", q("1"), q("50"))
        val painting = StepParameter(
            ParameterKind.MATERIAL,
            "Tinta",
            materialId = paint.materialId,
            unitId = paint.unitId,
            quantity = "0.2".toBigDecimal(),
        )
        val side = OrderPiece(
            "Lado",
            2,
            listOf(RouteStep("Corte"), RouteStep("Pintura", parameters = listOf(painting)), RouteStep("Montagem")),
            part,
            listOf(PieceInput(plate.materialId, "Corte", piecesPerPlate = 10, platesPerCut = 1)),
        )
        val sides = order.copy(quantity = 50, pieces = listOf(side), materials = listOf(plate, paint, box))
        fun released(on: ProductionOrder, quantity: Int, step: Int = 2) =
            StockParts.materialsToRelease(on, listOf(stock(step, quantity))).associate { it.name to it.quantity }
        assertEquals(mapOf("Tinta" to q("0.5")), released(sides, 5))
        assertEquals(mapOf("Placa" to q("1"), "Tinta" to q("0.5")), released(sides.copy(stockParts = listOf(stock(2, 5))), 5))
        assertEquals(mapOf("Placa" to q("1"), "Tinta" to q("1")), released(sides, 10))
        assertEquals(mapOf("Placa" to q("1")), released(sides, 10, step = 1))
        val line = StockParts.materialsToRelease(sides, listOf(stock(2, 10))).first { it.name == "Placa" }
        assertEquals(listOf<Any>(plate.materialId, plate.unitId, "PL"), listOf(line.materialId, line.unitId, line.unitCode))
    }

    /** O Painel leva 0,10 L de tinta por peça no Corte; a caixa (1 por kit) é item direto, que sai com os kits terminados. */
    private val ink = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("0.1"), q("10"))
    private val box = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "un", q("1"), q("100"))
    private val boxed = order.copy(
        pieces = listOf(panel.copy(inputs = listOf(PieceInput(ink.materialId, "Corte", q("0.1"))))),
        materials = listOf(ink, box),
    )

    private fun boxes(on: ProductionOrder, reports: List<StageReport>, vararg parts: StockPart) =
        StockParts.directDebit(on.inWork(), on.inWork().receiving(parts.toList()), reports).associate { it.name to it.quantity }

    /** A caixa dos kits que as prontas do estoque completam sai na recepção, uma vez: antes ou depois dos apontamentos. */
    @Test fun readyStockPaysTheBoxOfTheKitsItCompletes() {
        assertEquals(mapOf("Caixa" to q("5")), boxes(boxed, emptyList(), stock(3, 5)))
        assertEquals(mapOf("Caixa" to q("5")), boxes(boxed, listOf(report(0, 10), report(1, 10)), stock(3, 5)))
        assertEquals(mapOf("Caixa" to q("100")), boxes(boxed, emptyList(), stock(3, 100)))
        assertEquals(mapOf("Caixa" to q("3")), boxes(boxed.copy(stockParts = listOf(stock(3, 2))), emptyList(), stock(3, 3)))
        assertEquals(emptyMap<String, Any>(), boxes(boxed, emptyList(), stock(1, 5)))
        val pair = boxed.copy(pieces = boxed.pieces + panel.copy(name = "Fundo", partId = UUID.randomUUID()))
        assertEquals(emptyMap<String, Any>(), boxes(pair, emptyList(), stock(3, 5)))
        assertEquals(emptyMap<String, Any>(), boxes(boxed.copy(productSteps = listOf(RouteStep("Embalagem"))), emptyList(), stock(3, 5)))
    }

    /**
     * Depois da recepção, os apontamentos só levam a caixa dos kits novos: o previsto do Corte não mostra a caixa, com ou sem
     * apontamento vivo, e a última etapa leva a dos kits que ela termina.
     */
    @Test fun reportsNeverPayTheBoxOfReadyStockKits() {
        val received = boxed.copy(stockParts = listOf(stock(3, 5)))
        assertEquals(emptyMap<UUID, Any>(), MaterialUse.automatic(received.inWork(), emptyList()))
        val cut = report(0, 10)
        assertNull(MaterialUse.planned(received.inWork(), emptyList(), StageCommand(0, 0, 10))[box.materialId])
        assertNull(MaterialUse.planned(received.inWork(), listOf(cut.copy(reversed = true)), StageCommand(0, 0, 10))[box.materialId])
        val painted = listOf(cut, report(1, 10))
        val last = MaterialUse.planned(received.inWork(), painted, StageCommand(0, 2, 10))
        assertEquals(q("10"), Quantity.of(checkNotNull(last[box.materialId])))
    }

    @Test fun closingReturnsWhatIsStillWaiting() {
        val waiting = order.copy(stockParts = listOf(stock(1, 5))).inWork()
        assertEquals(2, StockParts.leftovers(waiting, listOf(report(0, 95), report(1, 98))).single().second)
        val first = stock(1, 3, "4")
        val second = stock(1, 2, null)
        val received = order.copy(stockParts = listOf(first, second, stock(3, 4)))
        assertEquals(listOf(first to 3, second to 2), StockParts.leftovers(received.inWork(), listOf(report(0, 91))))
        assertEquals(listOf(first to 2), StockParts.leftovers(received.inWork(), listOf(report(0, 91), report(1, 94))))
        assertEquals(emptyList<Any>(), StockParts.leftovers(received.inWork(), listOf(report(0, 91), report(1, 96))))
        assertEquals("Corte", StockParts.stage(received, first))
    }

    /** A OS de produto intermediário nunca recebe peças do estoque; a mesma peça recebida de novo não entra duas vezes. */
    @Test fun onlyNewPartsOfAProductOrderAreReceived() {
        val first = stock(1, 5)
        val received = order.copy(stockParts = listOf(first))
        val other = stock(1, 2)
        assertEquals(listOf(other), StockParts.receivable(received, listOf(first, other)))
        val intermediateProduct = order.copy(output = OrderOutput(order.productId, "PN", "Painel", UUID.randomUUID(), "un"))
        val refusal = assertThrows<IllegalStateException> { StockParts.receivable(intermediateProduct, listOf(other)) }
        assertEquals("A OS de produto intermediário não recebe peças do estoque", refusal.message)
    }

    /**
     * Na liberação, cada peça cadastrada com lote não iniciado pede da pronta até a primeira etapa: em Dobra entra na Pintura e em
     * Corte, na Dobra; a parada em Pintura, a última da rota, não é a pronta e fica de fora. A entrada numa etapa pede só a dela.
     */
    @Test fun needsGoFromReadyToTheFirstStage() {
        val need = PartNeeds.of(order.inWork(), listOf(report(0, 60)), PartNeeds::everyStage).single()
        assertEquals(listOf<Any?>(order.id, 0, part, 40), listOf(need.orderId, need.pieceIndex, need.partId, need.quantity))
        val ready = StageTarget(null, 3)
        assertEquals(listOf(ready, StageTarget("Dobra", 2), StageTarget("Corte", 1)), need.targets)
        assertEquals(listOf(StageTarget("Dobra", 2)), PartNeeds.of(order.inWork(), emptyList(), PartNeeds.at("Dobra")).single().targets)
        assertEquals(listOf(ready), PartNeeds.of(order.inWork(), emptyList(), PartNeeds.at(null)).single().targets)
        assertEquals(PartNeeds.of(order.inWork(), emptyList(), PartNeeds::everyStage), PartNeeds.unstarted(order, PartNeeds::everyStage))
        assertEquals(emptyList<StockNeed>(), PartNeeds.of(order.inWork(), emptyList(), PartNeeds.at("Lixa")))
        val second = order.copy(pieces = listOf(panel.copy(partId = null), panel))
        assertEquals(listOf(1), PartNeeds.of(second.inWork(), emptyList(), PartNeeds::everyStage).map { it.pieceIndex })
    }

    /** Sem lote por iniciar, sem peça cadastrada (OS antiga) ou na OS de produto intermediário, não há necessidade. */
    @Test fun noNeedWithoutLotPartOrProduct() {
        assertEquals(emptyList<StockNeed>(), PartNeeds.of(order.inWork(), listOf(report(0, 100)), PartNeeds::everyStage))
        val legacy = order.copy(pieces = listOf(panel.copy(partId = null)))
        assertEquals(emptyList<StockNeed>(), PartNeeds.of(legacy.inWork(), emptyList(), PartNeeds::everyStage))
        val intermediateProduct = order.copy(output = OrderOutput(order.productId, "PN", "Painel", UUID.randomUUID(), "un"))
        assertEquals(emptyList<StockNeed>(), PartNeeds.of(intermediateProduct.inWork(), emptyList(), PartNeeds::everyStage))
    }

    /** A liberação reserva só o que o estoque não cobre: 5 peças que não cortam deixam 0,5 L de tinta; a caixa não muda. */
    @Test fun releaseReservesOnlyWhatStockDoesNotCover() {
        assertEquals(listOf(q("9.5"), q("100")), PartNeeds.reservation(boxed, listOf(stock(1, 5))).map { it.required })
        assertEquals(listOf(q("10"), q("100")), PartNeeds.reservation(boxed, emptyList()).map { it.required })
        assertEquals(listOf(Quantity.ZERO, q("100")), PartNeeds.reservation(boxed, listOf(stock(3, 100))).map { it.required })
    }

    /** O que as peças poupam na liberação (o necessário menos o líquido) é lançado como reservado e devolvido; sem economia, nada. */
    @Test fun releaseSparesWhatStockCovers() {
        assertEquals(listOf(q("0.5")), PartNeeds.spared(boxed, listOf(stock(1, 5))).map { it.required })
        assertEquals(emptyList<Quantity>(), PartNeeds.spared(boxed, emptyList()).map { it.required })
        assertEquals(listOf(q("10")), PartNeeds.spared(boxed, listOf(stock(3, 100))).map { it.required })
    }

    /** Várias OS de uma vez: só as peças novas entram, o material sai pela OS e só quem recebe pronta completa kits. */
    @Test fun manyOrdersReceiveAtOnce() {
        val first = stock(1, 5)
        val received = boxed.copy(stockParts = listOf(first))
        val other = boxed.copy(id = UUID.randomUUID())
        val ready = stock(3, 2)
        val arriving = StockParts.receivable(listOf(received, other), mapOf(received.id to listOf(first), other.id to listOf(ready)))
        assertEquals(mapOf(other to listOf(ready)), arriving)
        val released = StockParts.materialsToRelease(arriving).mapValues { (_, lines) -> lines.map { it.quantity } }
        assertEquals(mapOf(other.id to listOf(q("0.2"))), released)
        assertEquals(arriving, StockParts.completing(arriving))
        assertEquals(emptyMap<ProductionOrder, Any>(), StockParts.completing(mapOf(other to listOf(stock(1, 2)))))
    }
}
