package erp

import erp.production.api.OrderPiece
import erp.production.domain.LostPart
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.SeparatedKits
import erp.production.domain.StageReport
import erp.production.domain.TakenParts
import erp.shared.kernel.RouteStep
import erp.stock.api.Separation
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/**
 * As bordas da conta das peças que a separação antiga tirou da própria OS ([TakenParts], nota de 30/12/2026 do ADR 0017). Cada
 * unidade leva 2 Painéis, que cortam e pintam, e 1 Fundo, que só corta. A separação levou, no máximo, as peças das unidades dela
 * que não gravou, o que a OS tinha terminado até aquela hora e o que ainda resta na OS.
 */
@Tag("unit")
class TakenPartsTest {
    private val start = Instant.parse("2026-12-30T08:00:00Z")
    private val earlier = start.plusSeconds(60)
    private val between = start.plusSeconds(120)
    private val made = start.plusSeconds(180)
    private val after = start.plusSeconds(240)
    private val panel = UUID.randomUUID()
    private val back = UUID.randomUUID()
    private val order = ProductionOrder(
        UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel duplo", 1, 100, start, start,
        listOf(
            OrderPiece("Painel", 2, listOf(RouteStep("Corte"), RouteStep("Pintura")), panel),
            OrderPiece("Fundo", 1, listOf(RouteStep("Corte")), back),
        ),
        emptyList(),
    )
    private val routed = order.copy(productSteps = listOf(RouteStep("Embalagem")))

    private fun painted(done: Int, at: Instant = start) = StageReport(UUID.randomUUID(), 0, 1, done, emptyList(), "Ana", at)

    private fun backs(done: Int) = StageReport(UUID.randomUUID(), 1, 0, done, emptyList(), "Ana", start)

    private fun packed(done: Int) = StageReport(UUID.randomUUID(), 2, 0, done, emptyList(), "Ana", after)

    private fun ready(quantity: Int, at: Instant? = null, piece: Int = 0, step: Int = 2) =
        StockPart(UUID.randomUUID(), piece, step, quantity, null, at)

    private fun lost(quantity: Int, at: Instant?, piece: Int = 0) = LostPart(UUID.randomUUID(), piece, quantity, at)

    /** A separação de [kits] unidades, com os Painéis [held] que ela gravou como da OS. */
    private fun separation(kits: Int, held: Int = 0, at: Instant = made, consumed: Int = 0, before: Int = 0, cancelled: Boolean = false) =
        Separation(UUID.randomUUID(), kits, consumed, cancelled, before, mapOf(panel to held).filterValues { it > 0 }, madeAt = at)

    /** As conferências [entries], cada uma na hora dela. */
    private fun checks(vararg entries: Pair<Instant, Long>) =
        { until: Instant -> entries.filter { (at, _) -> at <= until }.sumOf { (_, kits) -> kits } }

    /** Os Painéis da OS com cada separação, os gravados mais os recuperados. */
    private fun panels(work: OrderInWork, reports: List<StageReport>, checked: (Instant) -> Long = checks()) =
        TakenParts.of(work, reports, checked).separations.map { it.held[panel] ?: 0 }

    /** 10 unidades são 20 Painéis: gravar 10 deixa outros 10 por contar. */
    @Test fun eachSeparatedUnitTakesAllItsParts() {
        assertEquals(listOf(20), panels(order.inWork(listOf(separation(10))), listOf(painted(60))))
        val half = order.inWork(listOf(separation(10, held = 10)))
        assertTrue(TakenParts.unclear(half))
        assertEquals(listOf(20), panels(half, listOf(painted(60))))
    }

    /** As 20 unidades conferidas antes da separação levaram 40 dos 60 Painéis; os pintados e conferidos depois não mudam aquela hora. */
    @Test fun theUnitsCheckedBeforeTheSeparationHadAlreadyTakenTheirParts() {
        val reports = listOf(painted(40, after), painted(60))
        assertEquals(listOf(20), panels(order.inWork(listOf(separation(15))), reports, checks(start to 20, after to 5)))
    }

    /** As 10 unidades conferidas eram da separação anterior, que já tinha as peças delas: dos 40 pintados, 20 ainda estavam na OS. */
    @Test fun theUnitsOfAnEarlierSeparationAreNotTheOrdersOwn() {
        val work = order.inWork(listOf(separation(10, held = 20, at = earlier, consumed = 10), separation(15)))
        assertEquals(listOf(20, 20), panels(work, listOf(painted(20, after), painted(40)), checks(between to 10)))
    }

    /** Com roteiro do produto, saíram antes as 20 que a Embalagem já tinha tomado, conferidas ou não. */
    @Test fun withAProductRouteTheUnitsAlreadyTakenByItCount() {
        val work = routed.inWork(listOf(separation(15, before = 20)))
        assertEquals(listOf(20), panels(work, listOf(painted(40, after), packed(20), painted(60))))
    }

    /** A Embalagem tomou 11 depois da separação de 7: as outras 4 são da OS e ficam com os 8 Painéis delas; sobram 12 dos 20. */
    @Test fun theOrdersOwnUnitsKeepTheirPartsEvenWhenTakenLater() {
        assertEquals(listOf(12), panels(routed.inWork(listOf(separation(7))), listOf(packed(11), painted(20))))
    }

    /**
     * A OS tem 30 Painéis (20 pintados e 10 prontos do estoque, estes gravados na separação). Depois dela, 3 quebraram e 4
     * unidades da OS levaram 8: além dos 10 gravados, só restam 9 para a separação de 12.
     */
    @Test fun aSeparationNeverTakesMoreThanTheOrderStillHas() {
        val on = order.copy(stockParts = listOf(ready(10)), lostParts = listOf(lost(3, after)))
        assertEquals(listOf(19), panels(on.inWork(listOf(separation(12, held = 10))), listOf(painted(20)), checks(after to 4)))
    }

    /**
     * Dos 10 prontos do estoque, a primeira separação levou 6: dos 8 que a segunda gravou, 4 eram prontos e 4 pintados. Dos 9
     * pintados até ali, faltava contar 5.
     */
    @Test fun theReadyPartsGoToTheSeparationsInOrder() {
        val work = order.copy(stockParts = listOf(ready(10)))
            .inWork(listOf(separation(3, held = 6, at = earlier), separation(7, held = 8)))
        assertEquals(listOf(6, 13), panels(work, listOf(painted(7, after), painted(9))))
    }

    /**
     * Dos 12 gravados, 7 eram os prontos recebidos até a hora da separação, a de sem hora e a daquela hora; os outros 5 saíram
     * dos 10 pintados. O recebido depois, o parado na Pintura e o de outra linha não estavam prontos para ela.
     */
    @Test fun onlyTheReadyPartsReceivedByThenCount() {
        val received = listOf(ready(3), ready(4, made), ready(5, after), ready(6, start, step = 1), ready(8, start, piece = 1, step = 1))
        val work = order.copy(stockParts = received).inWork(listOf(separation(10, held = 12)))
        assertEquals(listOf(17), panels(work, listOf(painted(20, after), painted(10))))
    }

    /**
     * Até a hora da separação, também a dela, a OS pintou 20 e perdeu 3 (5 quebraram e 2 voltaram): a separação levou 17. A
     * quebra seguinte, a ainda sem hora e a do Fundo não tiram Painel daquela conta.
     */
    @Test fun thePartsFinishedByThenLeaveOutTheBrokenOnes() {
        val broken = listOf(lost(5, start), lost(-2, made), lost(4, after), lost(1, null), lost(4, start, piece = 1))
        val work = order.copy(lostParts = broken).inWork(listOf(separation(15)))
        assertEquals(listOf(17), panels(work, listOf(painted(30, after), painted(8, made), painted(12))))
    }

    /** O que a primeira separação levou já não estava na OS para a segunda, nem no que havia na hora nem no que resta hoje. */
    @Test fun theNextSeparationOnlyFindsWhatThePreviousOneLeft() {
        val reports = listOf(painted(30, after), painted(30))
        assertEquals(listOf(10, 20), panels(order.inWork(listOf(separation(5, at = earlier), separation(15))), reports))
        // Dos 30 da OS, 4 unidades dela levaram 8 depois: restam 22 para as duas.
        val both = order.inWork(listOf(separation(5, at = earlier), separation(10)))
        assertEquals(listOf(10, 12), panels(both, listOf(painted(30)), checks(after to 4)))
    }

    /** Não se sabe se as peças da cancelada voltaram antes da separação seguinte: na dúvida, os 20 gravados seguem com a OS. */
    @Test fun theRecordedPartsOfACancelledSeparationStayWithTheOrder() {
        val cancelled = separation(10, held = 20, at = earlier, cancelled = true)
        val work = order.inWork(listOf(cancelled, separation(15)))
        assertEquals(listOf(20, 10), panels(work, listOf(painted(30, after), painted(30))))
    }

    /** A cancelada só ficou com as peças das unidades que saíram dela, até as que gravou; a ativa fica com todas as gravadas. */
    @Test fun aCancelledSeparationReturnsThePartsOfTheUnitsThatNeverLeft() {
        fun out(consumed: Int, cancelled: Boolean) =
            SeparatedKits.held(order.inWork(listOf(separation(10, held = 15, consumed = consumed, cancelled = cancelled))), 0)
        assertEquals(listOf(15L, 6L, 15L), listOf(out(3, cancelled = false), out(3, cancelled = true), out(9, cancelled = true)))
    }

    /** Cada linha da OS tem a conta dela; a peça que aparece em duas linhas conta uma vez, na última, como na separação. */
    @Test fun everyLineOfTheOrderHasItsOwnCount() {
        val separated = listOf(separation(10))
        val reports = listOf(backs(6), painted(60))
        assertEquals(mapOf(panel to 20, back to 6), TakenParts.of(order.inWork(separated), reports, checks()).separations.single().held)
        val twice = order.copy(pieces = order.pieces.map { it.copy(partId = panel) })
        assertEquals(mapOf(panel to 6), TakenParts.of(twice.inWork(separated), reports, checks()).separations.single().held)
    }
}
