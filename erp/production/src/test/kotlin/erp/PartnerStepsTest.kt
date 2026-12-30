package erp

import erp.production.api.OrderPiece
import erp.production.api.PartnerStep
import erp.production.domain.AssemblyQueue
import erp.production.domain.Closure
import erp.production.domain.KitCheck
import erp.production.domain.LotYield
import erp.production.domain.OrderInWork
import erp.production.domain.PartnerProgress
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StepTotal
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget.Piece
import erp.shared.kernel.StepTarget.Product
import erp.shared.kernel.StepTarget.WholeKit
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/**
 * Dia na fábrica, R1-07 (decisão de 11/12/2026): o terceiro faz uma etapa da peça. As mandadas saem do disponível da etapa, as
 * devolvidas contam como concluídas nela e seguem no roteiro, a perdida lá é perda da etapa; a OS nunca passa do lote.
 */
@Tag("unit")
class PartnerStepsTest {
    private val now = Instant.parse("2026-12-11T19:00:00Z")
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "KC", "Kit Casinha Pedagógica", 1, 20, now, now,
        listOf(OrderPiece("Porta da casinha", 1, listOf(RouteStep("Corte Laser"), RouteStep("Pintura")), UUID.randomUUID())),
        emptyList(),
        productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")),
    )
    private val cut = report(0, 20)
    private val closure = Closure("Lote concluído", emptyMap(), null)

    private fun report(step: Int, quantity: Int, lost: Int = 0) =
        StageReport(UUID.randomUUID(), 0, step, quantity, emptyList(), "Júlia", now, lost)

    /** A OS com o terceiro na Pintura: [sent] mandadas (lote e complementos), [returned] devolvidas e [lost] perdidas lá. */
    private fun painting(sent: Long, returned: Long = 0, lost: Long = 0) =
        order.inWork(partner = listOf(PartnerStep(Piece(0, 1), sent, returned, lost, Money.ZERO)))

    private fun step(on: OrderInWork, reports: List<StageReport>, piece: Int = 0) = RoutingProgress.of(on, reports).pieces[piece].steps

    private fun q(count: Int) = Quantity.of(count.toBigDecimal())

    @Test fun thePiecesSentLeaveTheStageAndTheKanbanSaysHowManyAreWithThePartner() {
        val sent = painting(4)
        val pintura = step(sent, listOf(cut))[1]
        assertEquals(q(16), pintura.available)
        assertEquals(q(4), pintura.withPartner)
        assertEquals(q(0), pintura.completed)
        assertEquals(16, PartnerWork.waiting(sent, listOf(cut), Piece(0, 1)))
        // A Júlia só aponta 16 das 20.
        val before = RoutingProgress.of(sent, listOf(cut))
        val refusal =
            assertThrows<DomainError.Conflict> { RoutingProgress.accepts(sent, before, UUID.randomUUID(), StageCommand(0, 1, 17)) }
        assertEquals("Peças concluídas e perdidas acima do saldo disponível nesta etapa (16)", refusal.message)
        assertTrue(RoutingProgress.accepts(sent, before, UUID.randomUUID(), StageCommand(0, 1, 16)))
        assertEquals(20, PartnerWork.waiting(order.inWork(), emptyList(), Piece(0, 0)))
        assertEquals(0, PartnerWork.waiting(order.inWork(), listOf(cut), Piece(0, 0)))
        assertThrows<DomainError> { PartnerWork.waiting(order.inWork(), listOf(cut), Piece(0, 2)) }
    }

    @Test fun theRouteOfTheFindingEndsWithTheLotAndNeverAboveIt() {
        // 4 ao terceiro na Pintura, retorno 2 + 1 perda: 2 concluídas, 1 perdida, 1 ainda lá.
        val partial = step(painting(4, 2, 1), listOf(cut))[1]
        assertEquals(listOf(q(16), q(2), q(1), q(1)), listOf(partial.available, partial.completed, partial.lost, partial.withPartner))
        // Complemento de 1 (sai da fila da etapa) e retorno de 2: 4 concluídas pelo terceiro, nada mais com ele.
        val back = painting(5, 4, 1)
        assertEquals(15, PartnerWork.waiting(back, listOf(cut), Piece(0, 1)))
        val julia = report(1, 15)
        val done = RoutingProgress.of(back, listOf(cut, julia))
        val pintura = done.pieces[0].steps[1]
        assertEquals(listOf(q(0), q(19), q(1), q(0)), listOf(pintura.available, pintura.completed, pintura.lost, pintura.withPartner))
        // As 19 portas seguem para os kits da própria OS: a Montagem recebe 19, e o lote de 20 perde 1.
        assertEquals(q(19), done.pieces[1].steps[0].available)
        assertEquals(19, LotYield.attainable(back, listOf(cut, julia)))
    }

    @Test fun theReversalDoesNotLeaveAStageNegativeCountingThePartner() {
        val corte = report(0, 4)
        val sent = painting(4, 2)
        val refusal = assertThrows<DomainError.Conflict> {
            RoutingProgress.acceptsReversal(sent, listOf(corte), emptyMap(), UUID.randomUUID(), corte.requestId) { it }
        }
        assertEquals("As peças deste apontamento já seguiram no roteiro", refusal.message)
        assertTrue(RoutingProgress.acceptsReversal(order.inWork(), listOf(corte), emptyMap(), UUID.randomUUID(), corte.requestId) { it })
    }

    /**
     * As leituras do terceiro e do lote em cada caso: peça fora da OS, passo de outra peça, retorno ainda vazio, peça sem
     * roteiro ou sem quantidade por kit (não limitam o lote) e OS sem peça com roteiro (o lote inteiro).
     */
    @Test fun thePartnerReadsAndTheLotYieldCoverEveryPiece() {
        assertThrows<DomainError> { PartnerWork.waiting(order.inWork(), listOf(cut), Piece(3, 0)) }
        val lost = listOf(PartnerStep(Piece(0, 1), 4, 0, 1, Money.ZERO), PartnerStep(Product(0), 2, 0, 2, Money.ZERO))
        val two = order.inWork(partner = lost)
        assertEquals(listOf(1L, 2L), listOf(PartnerWork.lost(two, 0), PartnerWork.lost(two, 1)))
        val back = listOf(PartnerStep(Piece(0, 1), 4, 3, 0, Money.ZERO), PartnerStep(Piece(0, 0), 2, 0, 0, Money.ZERO))
        val assembled = PartnerStep(Product(1), 2, 2, 0, Money.ZERO)
        assertEquals(listOf(StepTotal(order.id, 0, 1, 3), StepTotal(order.id, 1, 1, 2)), PartnerWork.progress(order, back + assembled))
        val extras = listOf(OrderPiece("Adesivo", 1, emptyList()), OrderPiece("Brinde", 0, listOf(RouteStep("Corte"))))
        assertEquals(20, LotYield.attainable(order.inWork(), emptyList()))
        assertEquals(18, LotYield.attainable(order.copy(pieces = order.pieces + extras).inWork(), listOf(report(0, 18, lost = 2))))
        assertEquals(20, LotYield.attainable(order.copy(pieces = extras).inWork(), emptyList()))
    }

    /**
     * T2-09: a remessa por kit leva as prontas da OS (R1-07). Com roteiro do produto, os kits mandados saem da Montagem, como as
     * peças mandadas saem da etapa; sem ele, saem do que a conferência interna aceita, e o perdido no terceiro não volta a ser
     * kit. Os mandados antes de haver kit pronto não tiram nada (a remessa antiga, em que o terceiro montava com as dele).
     */
    @Test fun kitsSentToThePartnerLeaveTheAssemblyAndTheCheck() {
        val painted = listOf(cut, report(1, 20))
        // 3 kits mandados (2 no lote e 1 de complemento): 2 devolvidos e 1 perdido lá.
        val kit = PartnerStep(WholeKit, 3, 2, 1, Money.ZERO)
        val partners = listOf(kit, PartnerStep(Piece(0, 1), 4, 0, 0, Money.ZERO))
        val sent = order.inWork(partner = partners)
        assertEquals(listOf(3L, 1L), listOf(sent.partner.sentKits, sent.partner.steps.size.toLong()))
        assertEquals(q(17), step(sent, painted, piece = 1)[0].available)
        assertEquals(q(20), step(order.inWork(), painted, piece = 1)[0].available)
        // A OS-0004 do terceiro dia: 5 kits sem roteiro do produto, as peças de todos prontas e 2 devolvidos conferidos de fora.
        val loose = order.copy(quantity = 5, productSteps = emptyList()).inWork(partner = partners)
        assertEquals(2L, ReceiptPolicy.unchecked(loose, received = 2, returned = 2, finished = 5))
        assertEquals(0L, ReceiptPolicy.unchecked(loose, received = 2, returned = 2, finished = 0))
        val third = assertThrows<DomainError.Conflict> { ReceiptPolicy.acceptsKits(loose, KitCheck(3), null, 3, { 0 }, false) { 2 } }
        val kept = "A conferência passa do que a última etapa do roteiro concluiu e não foi ao terceiro: ela tem 2 unidades para conferir"
        assertEquals(kept, third.message)
        assertEquals(emptyList<StepTotal>(), PartnerWork.progress(order, listOf(kit)))
        assertEquals(3L, PartnerProgress(partners).sentKits)
        val away = PartnerProgress(partners + PartnerStep(WholeKit, 5, 1, 2, Money.ZERO))
        assertEquals(listOf(8L, 3L, 2L), listOf(away.sentKits, away.lostKits, away.awayKits))
    }

    /**
     * Achado 7 do manual: a OS de 3 unidades tem 2 separadas e nenhuma peça própria; as 3 vão ao terceiro. As separadas saem da
     * Montagem com elas, e a que volta ou se perde lá sai da separação: nada fica disponível, a conferir nem a separar.
     */
    @Test fun separatedKitsSentToThePartnerLeaveTheAssembly() {
        val two = Separation(UUID.randomUUID(), 2, 0, cancelled = false)
        fun kits(sent: Long, returned: Long = 0, lost: Long = 0) = listOf(PartnerStep(WholeKit, sent, returned, lost, Money.ZERO))
        val three = order.copy(quantity = 3)
        val away = three.inWork(listOf(two), kits(sent = 2))
        val assembly = step(away, emptyList(), piece = 1)[0]
        assertEquals(listOf(q(0), q(0)), listOf(assembly.available, assembly.fromStock))
        assertEquals(2, SeparatedKits.checkable(away, emptyList(), 2))
        val refusal = assertThrows<DomainError.Conflict> { SeparatedKits.requireCancellable(away, emptyList(), two.id) }
        assertEquals("As unidades desta separação já foram ao terceiro: ela sai com a devolução ou a perda delas", refusal.message)
        // Voltou 1 e 1 se perdeu: a perdida sai da separação. A 3ª foi sem peças da OS, e não há mais o que separar.
        val lost = three.inWork(listOf(two.copy(consumed = 1)), kits(sent = 2, returned = 1, lost = 1))
        assertEquals(mapOf(two.id to 1), SeparatedKits.lost(lost, emptyList(), received = 1))
        assertEquals(1, SeparatedKits.room(lost, emptyList(), emptyMap()))
        val done = three.inWork(listOf(two.copy(consumed = 2, lost = 1)), kits(sent = 3, returned = 2, lost = 1))
        assertEquals(q(0), step(done, emptyList(), piece = 1)[0].available)
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(done, emptyList(), received = 2))
        assertEquals(0, SeparatedKits.room(done, emptyList(), emptyMap()))
        SeparatedKits.requireClosable(done, emptyList())
        // As peças próprias que terminam depois não devolvem à separação a unidade perdida no terceiro.
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(done, listOf(report(1, 1), report(0, 1)), received = 2))
    }

    /**
     * A unidade que foi ao terceiro sem peças da OS (o terceiro monta com as dele) e já voltou não leva a separação feita depois
     * dela; a que ainda está lá leva.
     */
    @Test fun aSeparationMadeAfterTheReturnStaysInTheAssembly() {
        fun sent(returned: Long) = order.copy(quantity = 3).inWork(partner = listOf(PartnerStep(WholeKit, 2, returned, 0, Money.ZERO)))
        assertEquals(1, SeparatedKits.room(sent(2), emptyList(), emptyMap()))
        val before = SeparatedKits.requireSeparable(sent(2), emptyList(), 1, emptyMap())
        val third = sent(2).with(Separation(UUID.randomUUID(), 1, 0, cancelled = false, assembledBefore = before))
        assertEquals(q(1), step(third, emptyList(), piece = 1)[0].available)
        val feeding = SeparatedKits.requireSeparable(sent(0), emptyList(), 2, emptyMap())
        val fed = sent(0).with(Separation(UUID.randomUUID(), 2, 0, cancelled = false, assembledBefore = feeding))
        assertEquals(q(0), step(fed, emptyList(), piece = 1)[0].available)
    }

    /** O complemento de um kit perdido não toma o que a Montagem já apontou: sem kit na fila, o terceiro monta com as peças dele. */
    @Test fun theSupplementDoesNotTakeTheKitTheAssemblyAlreadyMade() {
        val assembled = StageReport(UUID.randomUUID(), 1, 0, 1, emptyList(), null, now)
        val made = listOf(assembled, report(1, 3), report(0, 3))
        val supplied = order.copy(quantity = 3).inWork(partner = listOf(PartnerStep(WholeKit, 3, 1, 1, Money.ZERO)))
        assertEquals(q(0), step(supplied, made, piece = 1)[0].available)
        assertEquals(1L, AssemblyQueue.unbacked(supplied, made))
    }

    /** Sem roteiro do produto, as unidades separadas que foram ao terceiro também saem do que a conferência interna aceita. */
    @Test fun separatedKitsSentToThePartnerLeaveTheCheckWithoutARoute() {
        val two = listOf(Separation(UUID.randomUUID(), 2, 1, cancelled = false))
        val partner = listOf(PartnerStep(WholeKit, 2, 1, 1, Money.ZERO))
        val sent = order.copy(quantity = 3, productSteps = emptyList()).inWork(two, partner)
        assertEquals(0L, ReceiptPolicy.unchecked(sent, received = 1, returned = 1, finished = 0))
    }

    /**
     * Achado 9 do manual (decisão de 22/12/2026): o terceiro faz só a Montagem do produto. As unidades saem dela, com as
     * separadas primeiro, e as devolvidas seguem para a Embalagem da fábrica; a perdida lá é perda da etapa e sai da separação.
     */
    @Test fun thePartnerDoesOneStepOfTheProduct() {
        val two = Separation(UUID.randomUUID(), 2, 0, cancelled = false)
        fun montagem(sent: Long, returned: Long = 0, lost: Long = 0) = listOf(PartnerStep(Product(0), sent, returned, lost, Money.ZERO))
        fun three(partner: List<PartnerStep> = emptyList()) = order.copy(quantity = 3).inWork(listOf(two), partner)
        assertEquals(2, PartnerWork.waiting(three(), emptyList(), Product(0)))
        val away = three(montagem(sent = 2))
        assertEquals(listOf(q(0), q(2)), step(away, emptyList(), piece = 1)[0].let { listOf(it.available, it.withPartner) })
        assertEquals(1L, PartnerWork.sendableKits(away, emptyList()))
        val gone = assertThrows<DomainError.Conflict> { SeparatedKits.requireCancellable(away, emptyList(), two.id) }
        assertEquals("As unidades desta separação já foram ao terceiro: ela sai com a devolução ou a perda delas", gone.message)
        val pending = assertThrows<DomainError.Conflict> { away.close(closure, null, 0) }
        assertEquals("Há produtos desta OS com terceiros", pending.message)
        val back = three(montagem(sent = 2, returned = 1, lost = 1))
        assertEquals(q(1), step(back, emptyList(), piece = 1)[1].available)
        assertEquals(mapOf(two.id to 1), SeparatedKits.lost(back, emptyList(), received = 0))
        assertEquals(listOf(0L, 1L), listOf(ReceiptPolicy.routeLost(back.order, emptyList()).toLong(), ReceiptPolicy.partnerLost(back)))
        // As peças das unidades mandadas a uma etapa saem do estoque de peças no envio, como as que a fábrica monta.
        val progress = PartnerWork.progress(back.order, back.partner.steps)
        assertEquals(2L, ReceiptPolicy.out(back, progress))
    }

    /** Achado 11 da validação: a unidade que a Montagem já tomou não vai mais ao terceiro. */
    @Test fun onlyTheKitsTheAssemblyDidNotTakeCanGoToThePartner() {
        val three = order.copy(quantity = 3)
        fun montagem(done: Int, lost: Int = 0) = StageReport(UUID.randomUUID(), 1, 0, done, emptyList(), null, now, lost)
        val sent = three.inWork(partner = listOf(PartnerStep(WholeKit, 1, 1, 0, Money.ZERO)))
        assertEquals(3L, PartnerWork.sendableKits(three.inWork(), emptyList()))
        assertEquals(0L, PartnerWork.sendableKits(three.inWork(), listOf(montagem(2, lost = 1))))
        assertEquals(1L, PartnerWork.sendableKits(sent, listOf(montagem(1))))
    }

    @Test fun theOrderDoesNotCloseWithPiecesAtThePartner() {
        val refusal = assertThrows<DomainError.Conflict> { painting(4, 2, 1).close(closure, null, 0) }
        assertEquals("Há peças desta OS com terceiros", refusal.message)
        assertTrue(painting(4, 3, 1).close(closure, null, 0))
    }

    /** Só as peças devolvidas da última etapa delas, numa OS sem roteiro do produto, podem completar unidades ao chegar. */
    @Test fun onlyPiecesReturnedFromTheirLastStepCompleteUnits() {
        fun completes(step: Int, returned: Long, on: ProductionOrder = order.copy(productSteps = emptyList())) =
            PartnerWork.completesKits(on.inWork(partner = listOf(PartnerStep(Piece(0, step), 4, returned, 0, Money.ZERO))))
        assertTrue(completes(step = 1, returned = 1))
        assertFalse(completes(step = 1, returned = 0))
        assertFalse(completes(step = 0, returned = 4))
        assertFalse(completes(step = 1, returned = 1, on = order))
    }

    /** A Montagem tomou 3 das 20: sem etapa escolhida, as outras 17 podem ir ao terceiro. Com 2 mandadas, 5 saíram da fila dela. */
    @Test fun theUnitsSentAndTheOnesTakenLeaveTheAssemblyQueue() {
        val assembled = StageReport(UUID.randomUUID(), 1, 0, 3, emptyList(), null, now)
        assertEquals(17L, PartnerWork.waiting(order.inWork(), listOf(assembled), WholeKit))
        val sent = order.inWork(partner = listOf(PartnerStep(WholeKit, 2, 0, 0, Money.ZERO)))
        assertEquals(5L, ReceiptPolicy.out(sent, listOf(StepTotal(order.id, 1, 0, 3))))
        // As 5 saíram de uma separação de 6: nenhuma leva peças da OS.
        val six = listOf(Separation(UUID.randomUUID(), 6, 0, cancelled = false))
        assertEquals(0L, ReceiptPolicy.routed(received = 0, returned = 0, six, taken = 3, sent = 2))
    }
}
