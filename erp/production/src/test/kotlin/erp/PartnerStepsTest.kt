package erp

import erp.production.api.OrderPiece
import erp.production.api.PartnerStep
import erp.production.api.StageReport
import erp.production.domain.KitCheck
import erp.production.domain.LotYield
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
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

    private fun report(step: Int, quantity: Int, lost: Int = 0) =
        StageReport(UUID.randomUUID(), 0, step, quantity, emptyList(), "Júlia", now, lost)

    /** A OS com o terceiro na Pintura: [sent] mandadas (lote e complementos), [returned] devolvidas e [lost] perdidas lá. */
    private fun painting(sent: Long, returned: Long = 0, lost: Long = 0) =
        order.withPartners(listOf(PartnerStep(0, 1, sent, returned, lost, Money.ZERO)))

    private fun step(on: ProductionOrder, reports: List<StageReport>, piece: Int = 0) = RoutingProgress.of(on, reports).pieces[piece].steps

    private fun q(count: Int) = Quantity.of(count.toBigDecimal())

    @Test fun thePiecesSentLeaveTheStageAndTheKanbanSaysHowManyAreWithThePartner() {
        val sent = painting(4)
        val pintura = step(sent, listOf(cut))[1]
        assertEquals(q(16), pintura.available)
        assertEquals(q(4), pintura.withPartner)
        assertEquals(q(0), pintura.completed)
        assertEquals(16, PartnerWork.waiting(sent, listOf(cut), 0, 1))
        // A Júlia só aponta 16 das 20.
        val before = RoutingProgress.of(sent, listOf(cut))
        val refusal =
            assertThrows<DomainError.Conflict> { RoutingProgress.accepts(sent, before, UUID.randomUUID(), StageCommand(0, 1, 17)) }
        assertEquals("Peças concluídas e perdidas acima do saldo disponível nesta etapa (16)", refusal.message)
        assertTrue(RoutingProgress.accepts(sent, before, UUID.randomUUID(), StageCommand(0, 1, 16)))
        assertEquals(20, PartnerWork.waiting(order, emptyList(), 0, 0))
        assertEquals(0, PartnerWork.waiting(order, listOf(cut), 0, 0))
        assertThrows<DomainError> { PartnerWork.waiting(order, listOf(cut), 0, 2) }
    }

    @Test fun theRouteOfTheFindingEndsWithTheLotAndNeverAboveIt() {
        // 4 ao terceiro na Pintura, retorno 2 + 1 perda: 2 concluídas, 1 perdida, 1 ainda lá.
        val partial = step(painting(4, 2, 1), listOf(cut))[1]
        assertEquals(listOf(q(16), q(2), q(1), q(1)), listOf(partial.available, partial.completed, partial.lost, partial.withPartner))
        // Complemento de 1 (sai da fila da etapa) e retorno de 2: 4 concluídas pelo terceiro, nada mais com ele.
        val back = painting(5, 4, 1)
        assertEquals(15, PartnerWork.waiting(back, listOf(cut), 0, 1))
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
        assertTrue(RoutingProgress.acceptsReversal(order, listOf(corte), emptyMap(), UUID.randomUUID(), corte.requestId) { it })
    }

    /**
     * As leituras do terceiro e do lote em cada caso: peça fora da OS, passo de outra peça, retorno ainda vazio, peça sem
     * roteiro ou sem quantidade por kit (não limitam o lote) e OS sem peça com roteiro (o lote inteiro).
     */
    @Test fun thePartnerReadsAndTheLotYieldCoverEveryPiece() {
        assertThrows<DomainError> { PartnerWork.waiting(order, listOf(cut), 3, 0) }
        val two = order.withPartners(listOf(PartnerStep(0, 1, 4, 0, 1, Money.ZERO), PartnerStep(1, 0, 2, 0, 2, Money.ZERO)))
        assertEquals(1, PartnerWork.lost(two, 0))
        val id = UUID.randomUUID()
        val partner = mapOf(id to listOf(PartnerStep(0, 1, 4, 3, 0, Money.ZERO), PartnerStep(0, 0, 2, 0, 0, Money.ZERO)))
        assertEquals(listOf(StepTotal(id, 0, 1, 3)), PartnerWork.progress(partner))
        val extras = listOf(OrderPiece("Adesivo", 1, emptyList()), OrderPiece("Brinde", 0, listOf(RouteStep("Corte"))))
        assertEquals(20, LotYield.attainable(order, emptyList()))
        assertEquals(18, LotYield.attainable(order.copy(pieces = order.pieces + extras), listOf(report(0, 18, lost = 2))))
        assertEquals(20, LotYield.attainable(order.copy(pieces = extras), emptyList()))
    }

    /**
     * T2-09: a remessa por kit leva as prontas da OS (R1-07). Com roteiro do produto, os kits mandados saem da Montagem, como as
     * peças mandadas saem da etapa; sem ele, saem do que a conferência interna aceita, e o perdido no terceiro não volta a ser
     * kit. Os mandados antes de haver kit pronto não tiram nada (a remessa antiga, em que o terceiro montava com as dele).
     */
    @Test fun kitsSentToThePartnerLeaveTheAssemblyAndTheCheck() {
        val painted = listOf(cut, report(1, 20))
        // 3 kits mandados (2 no lote e 1 de complemento): 2 devolvidos e 1 perdido lá.
        val kit = PartnerStep(-1, 0, 3, 2, 1, Money.ZERO)
        val sent = order.withPartners(listOf(kit, PartnerStep(0, 1, 4, 0, 0, Money.ZERO)))
        assertEquals(listOf(3L, 1L), listOf(sent.sentKits, sent.partnerSteps.size.toLong()))
        assertEquals(q(17), step(sent, painted, piece = 1)[0].available)
        assertEquals(q(20), step(order, painted, piece = 1)[0].available)
        // A OS-0004 do terceiro dia: 5 kits sem roteiro do produto, as peças de todos prontas e 2 devolvidos conferidos de fora.
        val loose = sent.copy(quantity = 5, productSteps = emptyList())
        assertEquals(2L, ReceiptPolicy.unchecked(loose, received = 2, returned = 2, emptyList(), finished = 5))
        assertEquals(0L, ReceiptPolicy.unchecked(loose, received = 2, returned = 2, emptyList(), finished = 0))
        val third = assertThrows<DomainError.Conflict> { ReceiptPolicy.acceptsKits(loose, KitCheck(3), null, 3, { 0 }, false) { 2 } }
        val kept = "A conferência passa do que a última etapa do roteiro concluiu e não foi ao terceiro: ela tem 2 unidades para conferir"
        assertEquals(kept, third.message)
        val id = UUID.randomUUID()
        assertEquals(emptyList<StepTotal>(), PartnerWork.progress(mapOf(id to listOf(kit))))
        assertEquals(mapOf(id to 3L), PartnerWork.sentKits(mapOf(id to listOf(kit, PartnerStep(0, 1, 4, 0, 0, Money.ZERO)))))
    }

    @Test fun theOrderDoesNotCloseWithPiecesAtThePartner() {
        val refusal = assertThrows<DomainError.Conflict> { painting(4, 2, 1).close("Lote concluído", null, 0) }
        assertEquals("Há peças desta OS com terceiros", refusal.message)
        assertTrue(painting(4, 3, 1).close("Lote concluído", null, 0))
    }
}
