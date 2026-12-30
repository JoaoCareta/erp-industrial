package erp

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.OrderPiece
import erp.production.api.StageSectors
import erp.production.domain.ExcessDestination
import erp.production.domain.ProductionOrder
import erp.production.domain.ProductionView
import erp.production.domain.RoutingProgress
import erp.production.domain.StageReport
import erp.production.domain.StageStart
import erp.production.domain.StageStartRules
import erp.production.domain.StageStartRules.withStarts
import erp.production.domain.StageStartView
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/** Início da etapa no Kanban (início e fim da tarefa): onde ele vale, um por pessoa e como o cartão o mostra. */
@Tag("unit")
class StageStartsTest {
    private val now = Instant.parse("2026-12-17T11:00:00Z")
    private val order = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "CR1", "Carrinho", 1, 10, now, now,
        listOf(OrderPiece("Roda", 4, listOf(RouteStep("Corte", "cut"), RouteStep("Montagem", "assembly")))),
        emptyList(),
        productSteps = listOf(RouteStep("Embalagem", "pack")),
    )
    private val ana = Actor("realm", "ana")
    private val bia = Actor("realm", "bia")
    private val morning = LocalDateTime.parse("2026-12-17T11:12:00")

    private fun report(step: Int, done: Int, excess: Int = 0) =
        StageReport(UUID.randomUUID(), 0, step, done, emptyList(), "Ana", now, excess = excess, excessTo = ExcessDestination.NEXT)

    private fun start(piece: Int, step: Int, who: Actor = ana, at: LocalDateTime = morning, id: UUID = UUID.randomUUID()) =
        StageStart(id, piece, step, who, if (who == ana) "Ana" else "Bia", at)

    private fun accepts(
        start: StageStart,
        reports: List<StageReport> = emptyList(),
        open: List<StageStart> = emptyList(),
        on: ProductionOrder = order,
    ) = StageStartRules.acceptsStart(on, RoutingProgress.of(on.inWork(), reports), open, start)

    /** A etapa aceita início quando aceitaria apontamento: tem peças do lote ou excedente; a primeira etapa zerada também recusa. */
    @Test fun aStageWithoutPiecesCannotStart() {
        val empty = assertThrows<DomainError.Conflict> { accepts(start(0, 1)) }
        assertEquals("Não há peças para iniciar nesta etapa", empty.message)
        assertThrows<DomainError.Conflict> { accepts(start(1, 0)) }
        assertTrue(accepts(start(0, 0)))
        val cut = listOf(report(0, 40, excess = 5))
        val spent = assertThrows<DomainError.Conflict> { accepts(start(0, 0), cut) }
        assertEquals("Não há peças para iniciar nesta etapa", spent.message)
        assertThrows<DomainError.Conflict> { accepts(start(0, 0), listOf(report(0, 40))) }
        assertTrue(accepts(start(0, 1), cut))
        assertTrue(accepts(start(0, 1), cut + report(1, 40)))
        assertThrows<DomainError.Conflict> { accepts(start(0, 1), cut + report(1, 40, excess = 5)) }
        assertTrue(accepts(start(1, 0), cut + report(1, 40)))
        val missing = assertThrows<DomainError.Invalid> { accepts(start(0, 2)) }
        assertEquals("Etapa ausente no roteiro da peça", missing.message)
        assertThrows<DomainError.Invalid> { accepts(start(2, 0)) }
        val closed = assertThrows<DomainError.Conflict> { accepts(start(0, 0), on = order.copy(closedAt = now)) }
        assertEquals("OS encerrada", closed.message)
    }

    /** A repetição da chave e o segundo início da mesma pessoa na etapa não gravam: vale o primeiro. */
    @Test fun eachPersonHasOneStartPerStage() {
        val first = start(0, 0)
        assertFalse(accepts(first, open = listOf(first)))
        assertFalse(accepts(first.copy(stepIndex = 1), open = listOf(first)))
        assertFalse(accepts(start(0, 0), open = listOf(first)))
        assertTrue(accepts(start(0, 0, bia), open = listOf(first)))
        assertTrue(accepts(start(0, 0), emptyList(), open = listOf(start(0, 1), start(1, 0))))
        val closed = order.copy(closedAt = now)
        assertFalse(accepts(first, open = listOf(first), on = closed))
        assertTrue(StageStartRules.cancels(listOf(first), first.id, ana))
        assertFalse(StageStartRules.cancels(listOf(first), first.id, bia))
        assertFalse(StageStartRules.cancels(listOf(first), UUID.randomUUID(), ana))
    }

    /** O cartão mostra os inícios da etapa do mais antigo, com os nomes; a chave vai só no da própria conta, que o cancela. */
    @Test fun theCardShowsTheOldestStartAndTheNames() {
        val late = start(0, 0, ana, morning.plusMinutes(30))
        val early = start(0, 0, bia, morning)
        val elsewhere = start(1, 0, bia, morning.minusHours(1))
        val work = RoutingProgress.of(order.inWork(), listOf(report(0, 40), report(1, 40))).withStarts(listOf(late, early, elsewhere), ana)
        val cut = work.pieces[0].steps[0]
        assertEquals(
            listOf(
                StageStartView(Instant.parse("2026-12-17T11:12:00Z"), false, null, "Bia"),
                StageStartView(Instant.parse("2026-12-17T11:42:00Z"), true, late.id, "Ana"),
            ),
            cut.starts,
        )
        assertEquals(emptyList<StageStartView>(), work.pieces[0].steps[1].starts)
        assertEquals(listOf(StageStartView(Instant.parse("2026-12-17T10:12:00Z"), false, null, "Bia")), work.pieces[1].steps[0].starts)
    }

    /** O nome de quem iniciou segue o campo de pessoas do setor da etapa (`board.data.people`), como o autor do apontamento. */
    @Test fun withoutPeopleTheNamesAreHidden() {
        val sectors = StageSectors(listOf("cut" to "Corte", "assembly" to "Montagem", "pack" to "Embalagem"))
        val work = RoutingProgress.of(order.inWork(), emptyList()).withStarts(listOf(start(0, 0, bia), start(0, 0)), ana)
        fun scope(people: Boolean) = RecordScope(GroupId("grupo"), true, emptySet(), false) { field, _ ->
            people || field != Permission.BOARD_PEOPLE.key
        }
        val hidden = checkNotNull(ProductionView.BOARD.projection(sectors, scope(false)).execution(work)).pieces[0].steps[0].starts
        assertEquals(listOf(null, null), hidden.map { it.person })
        assertEquals(listOf(false, true), hidden.map { it.mine })
        assertNull(hidden[0].id)
        val shown = checkNotNull(ProductionView.BOARD.projection(sectors, scope(true)).execution(work)).pieces[0].steps[0].starts
        assertEquals(listOf("Bia", "Ana"), shown.map { it.person })
    }
}
