package erp

import erp.production.api.OrderBundleLine
import erp.production.api.OrderPiece
import erp.production.domain.KitRecount
import erp.production.domain.LostPart
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RoutingProgress
import erp.production.domain.StageReport
import erp.production.domain.finishedProducts
import erp.production.domain.toReceive
import erp.shared.kernel.DomainError
import erp.shared.kernel.RouteStep
import erp.stock.api.Separation
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/** As unidades que as peças da OS fecham, as que levam a caixa e as que ainda faltam receber. A OS de 10 leva 1 Teto e 2 Lados. */
@Tag("unit")
class FinishedKitsTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val side = UUID.randomUUID()
    private val order = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "CS", "Casa", 1, 10, now, now,
        listOf(
            OrderPiece("Teto", 1, listOf(RouteStep("Corte")), UUID.randomUUID()),
            OrderPiece("Lado", 2, listOf(RouteStep("Corte")), side),
        ),
        emptyList(),
    )

    private fun cut(piece: Int, done: Int) = StageReport(UUID.randomUUID(), piece, 0, done, emptyList(), "Ana", now)

    /** Os 10 Tetos e os 10 Lados cortados. */
    private val reports = listOf(cut(1, 10), cut(0, 10))

    private fun ready(quantity: Int) = StockPart(UUID.randomUUID(), 1, 1, quantity, null)

    private fun taking(sides: Int) = Separation(UUID.randomUUID(), sides / 2, 0, cancelled = false, held = mapOf(side to sides))

    /** As unidades terminadas e as que levaram a caixa. */
    private fun counted(work: OrderInWork) = RoutingProgress.finished(work, reports) to RoutingProgress.boxed(work, reports)

    /**
     * Quem fecha a unidade é a peça mais atrasada, o Lado. Dos 10 cortados e 6 prontos do estoque, 2 quebraram e a separação levou
     * 2: 12 fecham 6. A caixa dos cortados saiu com o corte, e a dos que quebraram não volta: 14 Lados, 7 caixas.
     */
    @Test fun theMostDelayedPieceClosesTheUnits() {
        val kept = order.copy(stockParts = listOf(ready(6)), lostParts = listOf(LostPart(UUID.randomUUID(), 1, 2, now)))
        assertEquals(6L to 7L, counted(kept.inWork(listOf(taking(2)))))
    }

    /** A separação levou os 6 prontos e 4 dos cortados: restam 6 Lados, 3 unidades; a caixa dos 10 cortados já tinha saído. */
    @Test fun theCutPartsTakenByASeparationDoNotReturnTheirBox() {
        assertEquals(3L to 5L, counted(order.copy(stockParts = listOf(ready(6))).inWork(listOf(taking(10)))))
    }

    /** O apontamento que não terminou unidade nenhuma se estorna mesmo com outro mais novo na última etapa de outra peça. */
    @Test fun aReportThatClosedNoUnitIsReversedBeforeANewerOne() {
        val pieces = listOf(order.pieces[0].copy(steps = listOf(RouteStep("Corte"), RouteStep("Pintura"))), order.pieces[1])
        val roof = cut(0, 5)
        val work = order.copy(pieces = pieces).inWork()
        assertTrue(RoutingProgress.acceptsReversal(work, listOf(cut(1, 10), roof), emptyMap(), UUID.randomUUID(), roof.requestId) { it })
    }

    /** Falta receber o lote menos o recebido; o excedente conferido não deixa negativo. */
    @Test fun theUnitsToReceiveNeverGoBelowZero() {
        assertEquals(listOf(10, 6, 0, 0), listOf(0, 4, 10, 12).map(order::toReceive))
    }

    /** A conferência mexe no saldo do produto da OS e, no kit de produtos, no de cada produto que ele leva. */
    @Test fun aBundleAlsoMovesTheProductsItTakes() {
        val lines = listOf("BAN" to 1, "SHU" to 2).map { (code, each) -> OrderBundleLine(UUID.randomUUID(), code, code, each) }
        assertEquals(setOf(order.productId), order.finishedProducts())
        assertEquals(setOf(order.productId) + lines.map { it.productId }, order.copy(bundleLines = lines).finishedProducts())
    }

    /** Recontar de 8 para 11 com só 1 terminada sem conferência: o máximo é o já conferido mais essa 1. */
    @Test fun theRecountSaysTheMostTheRouteAllows() {
        val raised = KitRecount.open(ReceiptRevision(UUID.randomUUID(), 8, 8, 1), 1, 11, "Achados", 8, capacity = 20, available = 0)
        val refusal = assertThrows<DomainError.Conflict> { raised.requireFinished(8, unchecked = 1) }
        assertEquals(
            "A correção passa do que a última etapa do roteiro terminou: as conferências somariam 11 de no máximo 9 unidades. " +
                "Aponte antes a produção que falta",
            refusal.message,
        )
    }
}
