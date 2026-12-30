package erp

import erp.production.api.OrderPiece
import erp.production.domain.ProductionOrder
import erp.production.domain.StepTotal
import erp.shared.kernel.RouteStep
import erp.stock.api.Separation
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/** As peças da OS por peça cadastrada: a OS antiga, que não gravou a peça, e a que só recebeu peças do estoque. */
@Tag("unit")
class OrderPartsTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val part = UUID.randomUUID()

    /** A OS antiga de 20 unidades, com 2 Rodas em cada uma e sem a peça cadastrada na linha. */
    private val legacy = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "CR", "Carrinho", 1, 20, now, now,
        listOf(OrderPiece("Roda", 2, listOf(RouteStep("Corte")))), emptyList(),
        productSteps = listOf(RouteStep("Montagem")),
    )
    private val sheet = { _: ProductionOrder -> listOf(part) }

    /**
     * Das 30 Rodas cortadas, 10 unidades da OS usam 20 e 10 ficam guardadas para ela; das 3 unidades separadas, a Montagem tomou
     * 2, que usam 4 Rodas. Todas contam na peça da ficha publicada.
     */
    @Test fun thePartsOfALegacyOrderComeFromThePublishedSheet() {
        val cut = mapOf(legacy.id to listOf(StepTotal(legacy.id, 0, 0, 30)))
        val kits = mapOf(legacy.id to 10L)
        val work = listOf(legacy.inWork(parts = listOf(part)))
        assertEquals(mapOf(part to 20L), ProductionOrder.assembledParts(work, cut, kits, sheet))
        assertEquals(mapOf(legacy.id to mapOf(part to 10L)), ProductionOrder.heldParts(work, cut, kits, sheet))
        val separated = legacy.inWork(listOf(Separation(UUID.randomUUID(), 3, 0, cancelled = false)), parts = listOf(part))
        val assembled = mapOf(legacy.id to listOf(StepTotal(legacy.id, 1, 0, 2)))
        assertEquals(mapOf(part to 4L), ProductionOrder.separatedParts(listOf(separated), assembled, sheet))
    }

    /** Só a OS aberta guarda as peças que recebeu do estoque, mesmo sem apontamento: a encerrada já as devolveu. */
    @Test fun onlyAnOpenOrderHoldsThePartsItReceivedFromStock() {
        val received = legacy.copy(stockParts = listOf(StockPart(UUID.randomUUID(), 0, 1, 5, null)))
        val orders = listOf(received, legacy, received.copy(closedAt = now), received.copy(releasedAt = null))
        assertEquals(listOf(true, false, false, false), orders.map { it.holdsStockParts() })
    }
}
