package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.domain.Consumption
import erp.production.domain.MaterialUse
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.production.StockPart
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
        RoutingProgress.acceptsReversal(order.inWork(), on, emptyMap(), UUID.randomUUID(), target.requestId) { it }

    @Test fun anOlderReportOfTheStepIsReversedOnlyAfterTheNewerOnes() {
        assertEquals(mapOf(plate.materialId to 0.toBigDecimal()), MaterialUse.planned(order.inWork(), listOf(a), StageCommand(0, 0, 5)))
        val refusal = assertThrows<DomainError.Conflict> { reverses(reports, a) }
        assertEquals("Estorne antes os apontamentos mais recentes desta etapa", refusal.message)
        assertTrue(reverses(reports, b))
        assertTrue(reverses(listOf(b.copy(reversed = true), a), a))
    }

    @Test fun aReportOfAnotherStepOrPieceDoesNotHoldTheReversal() {
        val other = StageReport(UUID.randomUUID(), 1, 0, 5, emptyList(), "Ana", now)
        val two = order.copy(pieces = listOf(cut, cut.copy(name = "Roda", steps = listOf(RouteStep("Corte"), RouteStep("Pintura")))))
        assertTrue(RoutingProgress.acceptsReversal(two.inWork(), listOf(other, a), emptyMap(), UUID.randomUUID(), a.requestId) { it })
    }

    /**
     * A caixa sai com o apontamento que termina o kit. A e B (uma etapa cada): A aponta 10, B aponta 10 e leva as 10 caixas.
     * Estornar A derrubaria os kits que B pagou, e o novo apontamento de A levaria a caixa de novo: espera-se o estorno de B.
     */
    @Test fun theReportThatUndoesKitsFinishedByANewerOneWaitsForIt() {
        val pair = order.copy(quantity = 10, pieces = listOf(cut, cut.copy(name = "Roda")))
        val r1 = StageReport(UUID.randomUUID(), 0, 0, 10, emptyList(), "Ana", now)
        val r2 = StageReport(UUID.randomUUID(), 1, 0, 10, emptyList(), "Ana", now)
        fun reverses(on: List<StageReport>, target: StageReport) =
            RoutingProgress.acceptsReversal(pair.inWork(), on, emptyMap(), UUID.randomUUID(), target.requestId) { it }
        val refusal = assertThrows<DomainError.Conflict> { reverses(listOf(r2, r1), r1) }
        assertEquals("Estorne antes o apontamento mais recente que terminou unidades", refusal.message)
        assertTrue(reverses(listOf(r2, r1), r2))
        assertTrue(reverses(listOf(r2.copy(reversed = true), r1), r1))
        // Sem kit terminado, o parceiro não segura: a Roda parcial não fecha kit nenhum.
        val partial = r2.copy(quantity = 0, lost = 10)
        assertTrue(reverses(listOf(partial, r1), r1))
        // Revisão final, Minor 1: o apontamento só de excedente numa última etapa não termina kit e não segura o estorno.
        val excess = StageReport(UUID.randomUUID(), 0, 0, 0, emptyList(), "Ana", now, excess = 5)
        assertTrue(reverses(listOf(excess, r2, r1), r2))
    }

    /**
     * As 10 Rodas prontas do estoque e as 10 Casas de A terminam 10 kits. A caixa saiu com quem chegou por último: a recepção,
     * se as Rodas vieram depois de A, e então o estorno de A desfaria kits que a recepção pagou; ou o próprio A, que a devolve.
     */
    @Test fun theReportWhoseKitsTheReadyStockPartsPaidIsNotReversed() {
        val box = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "CX", q(1), q(10))
        val ready = StockPart(UUID.randomUUID(), 1, 1, 10, null)
        val pair = order.copy(
            quantity = 10,
            pieces = listOf(cut, cut.copy(name = "Roda")),
            materials = listOf(plate, box),
            stockParts = listOf(ready),
        )
        val unpaid = StageReport(UUID.randomUUID(), 0, 0, 10, emptyList(), "Ana", now)
        val refusal = assertThrows<DomainError.Conflict> {
            RoutingProgress.acceptsReversal(pair.inWork(), listOf(unpaid), emptyMap(), UUID.randomUUID(), unpaid.requestId) { it }
        }
        assertEquals(
            "As peças prontas do estoque já completaram unidades com este apontamento, e essa entrada não se estorna: " +
                "lance as peças que faltam em Estoque › Peças como Perda confirmada, " +
                "e a diferença de material como perda ao encerrar a OS",
            refusal.message,
        )
        val paid = unpaid.copy(consumption = listOf(Consumption(box.materialId, q(10))))
        assertTrue(RoutingProgress.acceptsReversal(pair.inWork(), listOf(paid), emptyMap(), UUID.randomUUID(), paid.requestId) { it })
        val half = unpaid.copy(consumption = listOf(Consumption(box.materialId, q(5))))
        assertThrows<DomainError.Conflict> {
            RoutingProgress.acceptsReversal(pair.inWork(), listOf(half), emptyMap(), UUID.randomUUID(), half.requestId) { it }
        }
    }
}
