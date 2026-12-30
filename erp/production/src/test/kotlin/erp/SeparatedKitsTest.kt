package erp

import erp.production.api.OrderPiece
import erp.production.api.PartnerStep
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageReport
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/**
 * As bordas da separação na OS com roteiro do produto ([SeparatedKits]): a vez de cada uma na fila da Montagem, o que ainda cabe no
 * lote e de quem é a unidade perdida. Cada unidade leva 2 Casinhas, que só cortam, e passa pela Montagem e pela Embalagem.
 */
@Tag("unit")
class SeparatedKitsTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val part = UUID.randomUUID()

    private fun lot(quantity: Int) = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "VN1", "Vila", 1, quantity, now, now,
        listOf(OrderPiece("Casinha", 2, listOf(RouteStep("Corte")), part)), emptyList(),
        productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")),
    )

    private fun separation(kits: Int, consumed: Int = 0, lost: Int = 0, before: Int = 0, cancelled: Boolean = false) =
        Separation(UUID.randomUUID(), kits, consumed, cancelled, before, lost = lost)

    private fun report(piece: Int, step: Int, done: Int, lost: Int = 0) =
        StageReport(UUID.randomUUID(), piece, step, done, emptyList(), "Ana", now, lost)

    private fun cut(done: Int) = report(0, 0, done)

    private fun assembled(done: Int) = report(1, 0, done)

    private fun packed(done: Int, lost: Int) = report(1, 1, done, lost)

    /** A remessa por unidade, em que o terceiro faz tudo. */
    private fun sent(kits: Long, returned: Long, lost: Long = 0) =
        listOf(PartnerStep(StepTarget.WholeKit, kits, returned, lost, Money.ZERO))

    /** As unidades disponíveis na Montagem e, delas, as que vieram da separação. */
    private fun waiting(work: OrderInWork, reports: List<StageReport>) =
        RoutingProgress.balances(work, reports)[1].first().let { it.available to it.fromStock }

    /** A Montagem toma as unidades na ordem das separações; a cancelada que não entregou nenhuma não segura a vez das outras. */
    @Test fun theUnitsLeaveTheQueueInTheOrderOfTheSeparations() {
        val (first, second) = separation(2) to separation(3)
        assertEquals(mapOf(first.id to 2L, second.id to 1L), SeparatedKits.used(listOf(first, second), taken = 3))
        val partly = separation(4, consumed = 1, cancelled = true)
        assertEquals(mapOf(partly.id to 1L, second.id to 2L), SeparatedKits.used(listOf(partly, second), taken = 3))
        val empty = separation(4, before = 5, cancelled = true)
        assertEquals(mapOf(second.id to 2L), SeparatedKits.used(listOf(empty, second), taken = 2))
    }

    /** As separadas saem da Montagem antes das da OS, e completam o lote sem passar dele. */
    @Test fun theSeparatedUnitsCompleteTheLotAndLeaveFirst() {
        assertEquals(3L to 1L, waiting(lot(5).inWork(listOf(separation(2))), listOf(assembled(1), cut(4))))
        // As Casinhas fecharam 4 das 5 unidades: das 3 separadas, só 1 ainda cabe.
        assertEquals(5L to 1L, waiting(lot(5).inWork(listOf(separation(3))), listOf(cut(8))))
    }

    /** As 10 Casinhas fecham 5 das 10 unidades: as que a OS guarda saem na separação e deixam o lugar delas; as usadas, não. */
    @Test fun theRoomCountsThePartsTheSeparationTakesFromTheOrder() {
        val work = lot(10).inWork()
        assertEquals(10, SeparatedKits.room(work, listOf(cut(10)), mapOf(part to 10L)))
        assertEquals(5, SeparatedKits.room(work, listOf(cut(10)), emptyMap()))
        // Sem roteiro do produto, a unidade se forma na conferência: cabe o lote.
        assertEquals(10, SeparatedKits.room(lot(10).copy(productSteps = emptyList()).inWork(), listOf(cut(10)), emptyMap()))
    }

    /**
     * A Montagem tinha tomado 3 unidades da OS quando a separação foi feita. Com o corte de 1 delas estornado, a etapa vive de 1
     * separada: cancelar a separação deixaria a Montagem com uma unidade que não existe.
     */
    @Test fun aSeparationThatSustainsTheAssemblyIsNotCancelled() {
        val separated = separation(2, before = 3)
        val work = lot(5).inWork(listOf(separated))
        SeparatedKits.requireCancellable(work, listOf(assembled(3), cut(6)), separated.id)
        val refusal = assertThrows<DomainError.Conflict> {
            SeparatedKits.requireCancellable(work, listOf(assembled(3), cut(4)), separated.id)
        }
        assertEquals(
            "A etapa Montagem já usou unidades desta separação: estorne os apontamentos dela antes de cancelar",
            refusal.message,
        )
    }

    /** A perda sai das separações em ordem, só do que nenhuma conferência levou: 1 da primeira, que tem outra conferida, e 1 da segunda. */
    @Test fun aLossLeavesTheOpenUnitsOfEachSeparationInOrder() {
        val (first, second) = separation(2, consumed = 1) to separation(2)
        val reports = listOf(packed(2, lost = 2), assembled(4))
        val work = lot(5).inWork(listOf(first, second))
        assertEquals(mapOf(first.id to 1, second.id to 1), SeparatedKits.lost(work, reports, received = 1))
        // Gravada a perda, a mesma conta não muda mais nada.
        val recorded = lot(5).inWork(listOf(first.copy(consumed = 2, lost = 1), second.copy(consumed = 1, lost = 1)))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(recorded, reports, received = 1))
    }

    /** A separada perdida no terceiro continua da separação, também depois de a OS montar 2 unidades com as peças dela. */
    @Test fun aUnitLostAtThePartnerStaysWithItsSeparation() {
        val work = lot(5).inWork(listOf(separation(2, consumed = 2, lost = 1)), sent(kits = 2, returned = 1, lost = 1))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(work, listOf(assembled(2), cut(4)), received = 1))
    }

    /**
     * O terceiro montou 3 unidades com as peças dele, já conferidas. A Montagem tomou 3 separadas e 2 da OS, e 1 de cada foi
     * conferida. Das 2 perdidas na Embalagem, a da OS sem conferência cobre 1; a outra é da separação.
     */
    @Test fun theUnitsThePartnerMadeWithItsOwnPartsCoverNoLoss() {
        val separated = separation(3, consumed = 1, before = 3)
        val work = lot(8).inWork(listOf(separated), sent(kits = 3, returned = 3))
        val reports = listOf(packed(3, lost = 2), assembled(5), cut(4))
        assertEquals(mapOf(separated.id to 1), SeparatedKits.lost(work, reports, received = 5))
        // Gravada, a perdida não conta como conferida da separação, e a conta não muda.
        val recorded = work.with(separated.copy(consumed = 2, lost = 1))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(recorded, reports, received = 5))
    }

    /**
     * As 3 unidades foram ao terceiro antes de haver peça pronta, e ele as montou com as peças dele: 2 voltaram e 1 se perdeu. A
     * separação de 2 veio depois; a unidade que a Montagem toma dela não paga a perda dele. A que a separação perdeu na Embalagem
     * volta a ela com o estorno.
     */
    @Test fun aLossOfTheUnitsThePartnerMadeIsOfNoSeparation() {
        val separated = separation(2, before = 3)
        val work = lot(6).inWork(listOf(separated), sent(kits = 3, returned = 2, lost = 1))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(work, listOf(assembled(1)), received = 2))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(work, listOf(packed(2, lost = 0), assembled(2)), received = 2))
        val reversed = work.with(separated.copy(consumed = 1, lost = 1))
        assertEquals(mapOf(separated.id to 0), SeparatedKits.lost(reversed, listOf(assembled(2)), received = 2))
    }

    /**
     * O terceiro levou as 2 da primeira separação e montou outras 2 com as peças dele, e as 4 se perderam: 2 são da separação que ele
     * levou, e as 2 dele não vão à segunda, feita depois, de que a Montagem tomou 1. Gravada a perda, a conta não muda mais nada.
     */
    @Test fun aPartnersLossTakesTheSeparatedUnitsItHadAndNoOther() {
        val (gone, later) = separation(2) to separation(2, before = 4)
        val partner = sent(kits = 4, returned = 0, lost = 4)
        val reports = listOf(assembled(1))
        assertEquals(mapOf(gone.id to 2), SeparatedKits.lost(lot(8).inWork(listOf(gone, later), partner), reports, received = 0))
        val recorded = lot(8).inWork(listOf(gone.copy(consumed = 2, lost = 2), later), partner)
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(recorded, reports, received = 0))
    }

    /**
     * O terceiro montou 3 unidades com as peças dele: 2 voltaram e 1 se perdeu. A Montagem tomou 3 separadas e 2 da OS, e 1 de cada
     * foi conferida. Das 2 perdidas na Embalagem, a da OS sem conferência cobre 1; a outra é da separação.
     */
    @Test fun aLossAtThePartnerDoesNotCoverTheOneInTheRoute() {
        val separated = separation(3, consumed = 1, before = 3)
        val work = lot(8).inWork(listOf(separated), sent(kits = 3, returned = 2, lost = 1))
        val reports = listOf(packed(3, lost = 2), assembled(5), cut(4))
        assertEquals(mapOf(separated.id to 1), SeparatedKits.lost(work, reports, received = 4))
    }
}
