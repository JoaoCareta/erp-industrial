package erp

import erp.production.api.AssembledParts
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.application.ReceivedAt
import erp.production.application.assembled
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/** A tendência da peça na quinzena: cada conferência vezes as peças por kit da OS. */
@Tag("unit")
class AssembledPartsTest {
    private val at = Instant.parse("2026-12-21T12:00:00Z")

    @Test fun eachReceiptAssemblesTheRegisteredPiecesOfItsOrder() {
        val wheel = UUID.randomUUID()
        val order = UUID.randomUUID()
        val pieces = listOf(OrderPiece("Roda", 4, emptyList(), wheel), OrderPiece("Adesivo", 1, emptyList()))
        val view =
            OrderView(order, 1, UUID.randomUUID(), "C", "Carrinho", 1, 10, at, at, pieces, emptyList(), status = OrderStatus.RELEASED)
        val unseen = ReceivedAt(UUID.randomUUID(), at, 5)
        assertEquals(listOf(AssembledParts(wheel, at, 12)), assembled(listOf(ReceivedAt(order, at, 3), unseen), mapOf(order to view)))
    }
}
