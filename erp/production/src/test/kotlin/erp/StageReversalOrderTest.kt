package erp

import erp.production.api.Consumption
import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.api.StageReport
import erp.production.domain.MaterialUse
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.DomainError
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
 * Revisão final da Economia (I1): a placa do corte sai por corte inteiro, e o previsto de cada apontamento conta as peças já
 * apontadas na etapa. Com 10 Casas por placa, A aponta 5 e baixa 1 placa; B aponta mais 5 e não baixa nada, porque a placa de
 * A as cobre. Estornar A antes de B devolveria a placa que cobre as peças de B: o lote inteiro sairia sem placa.
 */
@Tag("unit")
class StageReversalOrderTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val plate = OrderMaterial(UUID.randomUUID(), "Placa", UUID.randomUUID(), "PL", q(1), q(2))
    private val cut = OrderPiece("Casa", 1, listOf(RouteStep("Corte")), inputs = listOf(PieceInput(plate.materialId, "Corte", null, 10, 1)))
    private val order = ProductionOrder(UUID.randomUUID(), 1, UUID.randomUUID(), "K", "Kit", 1, 20, now, now, listOf(cut), listOf(plate))

    private fun report(plates: Int) = StageReport(UUID.randomUUID(), 0, 0, 5, listOf(Consumption(plate.materialId, q(plates))), "Ana", now)

    private fun q(count: Int) = Quantity.of(count.toBigDecimal())

    private val a = report(1)
    private val b = report(0)

    /** Os apontamentos chegam do mais novo para o mais antigo, como `StageReports.forOrder` os lê. */
    private val reports = listOf(b, a)

    private fun reverses(on: List<StageReport>, target: StageReport) =
        RoutingProgress.acceptsReversal(order, on, emptyMap(), UUID.randomUUID(), target.requestId) { it }

    @Test fun anOlderReportOfTheStepIsReversedOnlyAfterTheNewerOnes() {
        assertEquals(mapOf(plate.materialId to 0.toBigDecimal()), MaterialUse.planned(order, listOf(a), StageCommand(0, 0, 5)))
        val refusal = assertThrows<DomainError.Conflict> { reverses(reports, a) }
        assertEquals("Estorne antes os apontamentos mais recentes desta etapa", refusal.message)
        assertTrue(reverses(reports, b))
        assertTrue(reverses(listOf(b.copy(reversed = true), a), a))
    }

    @Test fun aReportOfAnotherStepOrPieceDoesNotHoldTheReversal() {
        val other = StageReport(UUID.randomUUID(), 1, 0, 5, emptyList(), "Ana", now)
        val two = order.copy(pieces = listOf(cut, cut.copy(name = "Roda")))
        assertTrue(RoutingProgress.acceptsReversal(two, listOf(other, a), emptyMap(), UUID.randomUUID(), a.requestId) { it })
    }
}
