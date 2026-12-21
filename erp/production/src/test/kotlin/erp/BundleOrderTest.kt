package erp

import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.StageReport
import erp.production.domain.MaterialUse
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageCommand
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/**
 * Kit de produtos (ADR 0028): a OS de kit não tem peças. As unidades entram na etapa do kit só pela separação dos produtos, e a
 * caixa, item direto, sai na última etapa pelas unidades embaladas.
 */
@Tag("unit")
class BundleOrderTest {
    private val now = Instant.parse("2026-12-21T12:00:00Z")
    private val carton =
        OrderMaterial(
            UUID.randomUUID(),
            "Caixa",
            UUID.randomUUID(),
            "CX",
            Quantity.of("1".toBigDecimal()),
            Quantity.of("30".toBigDecimal()),
        )
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "KN", "Kit Ninja", 1, 30, now, now, emptyList(), listOf(carton),
        productSteps = listOf(RouteStep("Embalagem", "montagem")),
        bundleLines = listOf(
            OrderBundleLine(UUID.randomUUID(), "BAN", "Bandana", 1),
            OrderBundleLine(UUID.randomUUID(), "SHU", "Shuriken", 2),
        ),
    )

    private fun report(done: Int, lost: Int = 0) = StageReport(UUID.randomUUID(), 0, 0, done, emptyList(), "Ana", now, lost)

    @Test fun aBundleOrderTakesUnitsOnlyFromItsSeparations() {
        assertTrue(order.bundle)
        assertEquals(0L, RoutingProgress.balances(order, emptyList()).single().single().available)
        assertEquals(30, SeparatedKits.room(order, emptyList(), emptyMap()))
        val separated = order.withSeparations(listOf(Separation(UUID.randomUUID(), 10, 0, false)))
        assertEquals(10L, RoutingProgress.balances(separated, emptyList()).single().single().available)
        assertEquals(20, SeparatedKits.room(separated, emptyList(), emptyMap()))
        assertEquals(4L, RoutingProgress.finished(separated, listOf(report(4, 1))))
    }

    @Test fun aBundleOrderDebitsItsRawMaterialsAtTheLastStep() {
        val separated = order.withSeparations(listOf(Separation(UUID.randomUUID(), 10, 0, false)))
        assertTrue(MaterialUse.isAutomatic(separated, carton))
        assertEquals(
            mapOf(carton.materialId to "8.000000".toBigDecimal()),
            MaterialUse.planned(separated, emptyList(), StageCommand(0, 0, 8, lost = 2)),
        )
    }

    @Test fun aBundleOrderShowsItsProducts() {
        assertEquals(order.bundleLines, order.view().bundleLines)
    }
}
