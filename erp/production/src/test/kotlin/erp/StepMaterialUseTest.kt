package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.domain.MaterialUse
import erp.production.domain.ProductionOrder
import erp.production.domain.StageCommand
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/**
 * Decisão D2 do merge do #44 no #45: o material da etapa da ficha do produto sai no apontamento da etapa, uma vez só. A OS de 10
 * kits leva 2 Casas por kit, com 0,5 L de tinta por kit na Pintura, e o roteiro do produto com 1 caixa por kit na Embalagem; a
 * outra caixa do kit é item direto.
 */
@Tag("unit")
class StepMaterialUseTest {
    private val now = Instant.parse("2026-12-08T12:00:00Z")
    private val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("0.5"), q("5"))
    private val carton = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "CX", q("2"), q("20"))
    private val house = OrderPiece("Casa", 2, listOf(RouteStep("Corte"), RouteStep("Pintura", parameters = listOf(uses(paint, "0.5")))))
    private val packing = RouteStep("Embalagem", parameters = listOf(uses(carton, "1")))
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "K", "Kit", 1, 10, now, now, listOf(house), listOf(paint, carton),
        productSteps = listOf(packing),
    )

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun uses(material: OrderMaterial, perKit: String) = StepParameter(
        ParameterKind.MATERIAL,
        material.name,
        materialId = material.materialId,
        unitId = material.unitId,
        quantity = perKit.toBigDecimal(),
    )

    private fun report(piece: Int, step: Int, done: Int) = StageReport(UUID.randomUUID(), piece, step, done, null, "Ana", now)

    private fun debit(piece: Int, step: Int, done: Int, reports: List<StageReport> = emptyList()) =
        MaterialUse.debit(order, reports, StageCommand(piece, step, done, null, 0)).associate { it.materialId to it.quantity.toString() }

    /** A tinta da Pintura sai por Casa apontada (0,5 L por kit ÷ 2 Casas por kit), com conta cumulativa nas seis casas. */
    @Test fun thePieceStepMaterialLeavesPerReportedPiece() {
        assertEquals(mapOf(paint.materialId to "1"), debit(0, 1, 4))
        assertEquals(mapOf(paint.materialId to "0.25"), debit(0, 1, 1, listOf(report(0, 1, 4))))
        assertEquals(emptyMap<UUID, String>(), debit(0, 0, 20))
    }

    /** A caixa da Embalagem sai por kit apontado no roteiro do produto; o kit terminado leva só a caixa direta, não a da etapa. */
    @Test fun theProductStepMaterialLeavesPerKitAndNotAgainAtTheEnd() {
        val pieces = listOf(report(0, 0, 20), report(0, 1, 20))
        assertEquals(mapOf(carton.materialId to "6"), debit(1, 0, 3, pieces))
        val whole = MaterialUse.automatic(order, pieces + report(1, 0, 10))
        assertEquals(listOf("5", "20"), listOf(paint, carton).map { Quantity.of(whole.getValue(it.materialId)).toString() })
    }

    @Test fun anOrderWithStepMaterialsHasAutomaticUse() {
        assertTrue(MaterialUse.automated(order))
        val plain = RouteStep("Pintura", parameters = listOf(StepParameter(ParameterKind.TIME, "Secar", minutes = 2.toBigDecimal())))
        assertFalse(MaterialUse.automated(order.copy(pieces = listOf(house.copy(steps = listOf(plain))), productSteps = emptyList())))
    }
}
