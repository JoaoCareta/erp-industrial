package erp

import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceProgress
import erp.production.api.StageCard
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageTotal
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/** Saldos do roteiro, validação do apontamento e colunas do Kanban, sem banco. */
@Tag("unit")
class RoutingRulesTest {
    private val now = Instant.parse("2026-12-02T12:00:00Z")
    private val mdf = OrderMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "pl", q("0.5"), q("5"))
    private val order = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "VN1", "Vila", 1, 10, now, now,
        listOf(
            OrderPiece("Casinha", 2, listOf(RouteStep("Corte"), RouteStep("Pintura"))),
            OrderPiece("Roda", 1, listOf(RouteStep("Corte"))),
        ),
        listOf(mdf),
    )

    private fun report(piece: Int, step: Int, quantity: Int, lost: Int = 0, used: String? = null) = StageReport(
        UUID.randomUUID(),
        piece,
        step,
        quantity,
        used?.let { Consumption(mdf.materialId, q(it)) },
        "Ana",
        now,
        lost,
    )

    private val reports = listOf(report(0, 0, 12, 2, "1.5"), report(0, 1, 5), report(1, 0, 10, used = "0.5"))
    private val before = RoutingProgress.of(order, reports)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun accepts(command: StageCommand, request: UUID = UUID.randomUUID(), on: ProductionOrder = order) =
        RoutingProgress.accepts(on, before, request, command)

    private fun pieces(count: Long) = Quantity.of(count.toBigDecimal())

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    @Test fun routeIsThePieceStepsOrTheProductStepsAfterTheLastPiece() {
        val packing = listOf(RouteStep("Embalagem"))
        assertEquals(order.pieces[1].steps, order.route(1))
        assertNull(order.route(order.pieces.size))
        assertEquals(packing, order.copy(productSteps = packing).route(order.pieces.size))
        assertNull(order.copy(productSteps = packing).route(order.pieces.size + 1))
        assertNull(order.route(-1))
    }

    @Test fun eachStepReceivesWhatThePreviousOneCompleted() {
        val expected = Execution(
            order.id, 7, "Vila", 10, 1,
            listOf(
                PieceProgress(
                    0,
                    "Casinha",
                    pieces(20),
                    listOf(
                        StageProgress(0, "Corte", q("6"), q("12"), lost = q("2")),
                        StageProgress(1, "Pintura", q("7"), q("5"), lost = q("0")),
                    ),
                ),
                PieceProgress(1, "Roda", pieces(10), listOf(StageProgress(0, "Corte", q("0"), q("10"), lost = q("0")))),
            ),
            listOf(MaterialProgress(mdf.materialId, "MDF", "pl", q("5"), q("2"), q("3"))),
            reports,
            productId = order.productId,
        )
        assertEquals(expected, before)
        assertEquals(Quantity.ZERO, RoutingProgress.of(order.copy(closedAt = now), reports).materials.single().remaining)
        conflict { RoutingProgress.of(order.copy(releasedAt = null), reports) }
    }

    @Test fun reportsStayWithinTheStepBalance() {
        assertTrue(accepts(StageCommand(0, 0, 0, null, lost = 1)))
        assertTrue(accepts(StageCommand(0, 0, 4, Consumption(mdf.materialId, q("1")), lost = 2)))
        assertTrue(accepts(StageCommand(0, 1, 7, null)))
        conflict { accepts(StageCommand(0, 0, 5, null, lost = 2)) }
        conflict { accepts(StageCommand(0, 1, 8, null)) }
        conflict { accepts(StageCommand(1, 0, 1, null)) }
        conflict { accepts(StageCommand(0, 0, 1, Consumption(UUID.randomUUID(), q("1")))) }
        conflict { accepts(StageCommand(0, 0, 1, null), on = order.copy(closedAt = now)) }
        for (wrong in listOf(StageCommand(0, 0, 0, null), StageCommand(0, 0, -1, null, 2), StageCommand(0, 0, 2, null, -1))) {
            assertThrows<DomainError.Invalid> { accepts(wrong) }
        }
        for (missing in listOf(StageCommand(0, 2, 1, null), StageCommand(2, 0, 1, null), StageCommand(-1, 0, 1, null))) {
            assertThrows<DomainError> { accepts(missing) }
        }
    }

    @Test fun aRepeatedKeyIsAcceptedOnlyWithTheSameData() {
        val recorded = reports.first()
        val same = StageCommand(0, 0, 12, recorded.consumption, lost = 2)
        assertFalse(accepts(same, recorded.requestId))
        assertFalse(accepts(same, recorded.requestId, order.copy(closedAt = now)))
        conflict { accepts(same.copy(quantity = 11), recorded.requestId) }
    }

    @Test fun kanbanColumnsFollowTheRouteAndCollectFinishedPieces() {
        fun card(piece: Int, name: String, step: Int?, quantity: String) = StageCard(order.id, 7, piece, name, step, q(quantity))
        val columns = RoutingProgress.columns(listOf(before))
        assertEquals(
            listOf(
                StageTotal("Corte", listOf(card(0, "Casinha", 0, "6"))),
                StageTotal("Pintura", listOf(card(0, "Casinha", 1, "7"))),
                StageTotal(null, listOf(card(0, "Casinha", null, "5"), card(1, "Roda", null, "10"))),
            ),
            columns,
        )
        assertEquals("15" to 2, columns.last().quantity.toString() to columns.last().cardCount)
        assertEquals(emptyList<StageTotal>(), RoutingProgress.columns(emptyList()))
        // Uma peça sem etapas visíveis não gera cartão de concluídas.
        val hidden = before.pieces.first().copy(pieceIndex = 2, steps = emptyList())
        assertEquals(columns, RoutingProgress.columns(listOf(before.copy(pieces = before.pieces + hidden))))
    }
}
