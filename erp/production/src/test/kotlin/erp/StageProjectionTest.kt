package erp

import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.PieceProgress
import erp.production.api.ProtectedField
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageSectors
import erp.production.domain.StageProjection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

@Tag("unit")
class StageProjectionTest {
    private val cut = StageProgress(0, "Corte", "4", "2")
    private val paint = StageProgress(1, "Pintura", "2", "1")
    private val assembly = StageProgress(2, "Montagem", "1", "0")
    private val piece = PieceProgress(0, "Roda", "6", listOf(cut, paint, assembly))
    private fun report(step: Int) = StageReport(UUID.randomUUID(), 0, step, 1, null, "Pessoa de teste", Instant.EPOCH)
    private val work = Execution(
        UUID.randomUUID(), 7, "Carrinho", 6, 1, listOf(piece),
        listOf(
            MaterialProgress(UUID.randomUUID(), "MDF", "pl", "1", "1", "0"),
        ),
        listOf(report(0), report(1)), productId = UUID.randomUUID(),
    )
    private val labels = StageSectors(listOf("cut" to "Corte", "paint" to "Pintura", "assm" to "Montagem"))

    @Test fun keepsOnlyPermittedStepsAndReportsWithoutReindexingOrSharingOrderWideData() {
        val filter = StageProjection(labels, false, { it == "paint" }, { _, _ -> false })
        val result = requireNotNull(filter.execution(work))
        assertEquals(listOf(paint), result.pieces.single().steps)
        assertEquals(false, result.pieces.single().includesLastStep)
        assertEquals(listOf(1), result.reports.map { it.stepIndex })
        assertNull(result.reports.single().actor)
        assertTrue(result.materials.isEmpty())
        assertNull(filter.execution(work.copy(pieces = listOf(piece.copy(steps = listOf(cut))))))
    }

    @Test fun inSectorNeedsAResolvedSectorThatPassesTheCheck() {
        val filter = StageProjection(labels, true, { true }, { _, _ -> true })
        assertTrue(filter.inSector("Pintura") { it == "paint" })
        assertFalse(filter.inSector("Pintura") { it == "cut" })
        assertFalse(filter.inSector("Sem setor correspondente") { true })
    }

    @Test fun removesUnknownAndAmbiguousStepsAndOrphanReports() {
        val scoped = StageProjection(labels, false, { it == "paint" }, { _, _ -> true }) { false }
        val unknown = work.copy(pieces = listOf(piece.copy(steps = listOf(paint.copy(name = "Sem setor correspondente")))))
        assertNull(scoped.execution(unknown))
        val empty = work.copy(pieces = emptyList())
        assertNull(scoped.execution(empty))
        val all = StageProjection(labels, true, { true }, { _, _ -> true })
        assertTrue(requireNotNull(all.execution(empty)).reports.isEmpty())
        val visible = requireNotNull(scoped.execution(work))
        assertEquals(false, visible.pieces.single().steps.single().canReport)
        assertEquals("Pessoa de teste", visible.reports.single().actor)
    }

    private val output = OrderOutput(UUID.randomUUID(), "INT", "Intermediário", UUID.randomUUID(), "un")
    private val order = OrderView(
        UUID.randomUUID(), 7, UUID.randomUUID(), "KIT", "Carrinho", 1, 6, Instant.EPOCH, Instant.EPOCH,
        listOf(OrderPiece("Roda", 4, listOf("Corte", "Pintura")), OrderPiece("Eixo", 1, listOf("Corte"))),
        listOf(OrderMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "pl", "1", "6")),
        closureReason = "Concluída", output = output, status = OrderStatus.CLOSED,
    )

    @Test fun sectorialOrdersKeepOnlyPermittedStepsAndLeaveOrderWideDataOut() {
        val costs = { key: ProtectedField, sector: String? -> key == ProtectedField.COSTS && sector == null }
        val painter = StageProjection(labels, false, { it == "paint" }, costs)
        assertEquals(
            order.copy(
                pieces = listOf(OrderPiece("Roda", 4, listOf("Pintura"))),
                materials = emptyList(),
                closureReason = null,
                output = null,
                partial = true,
            ),
            painter.order(order),
        )
        assertNull(StageProjection(labels, false, { it == "assm" }, costs).order(order))
        val all = StageProjection(labels, true, { false }, costs)
        assertEquals(order.copy(canSeeInternalCosts = true), all.order(order))
        assertEquals(order.copy(output = null), all.fullOrder(order.copy(output = null)))
        assertEquals(false, StageProjection(labels, true, { false }, { _, _ -> false }).fullOrder(order).canSeeInternalCosts)
        assertTrue(painter.allowsField(ProtectedField.COSTS, "Etapa sem setor"))
        assertFalse(painter.allowsField(ProtectedField.COSTS, "Pintura"))
    }

    @Test fun onlyTheWholeUnitSeesMaterialConsumption() {
        val used = report(1).copy(consumption = Consumption(UUID.randomUUID(), "2"))
        val withUse = work.copy(reports = listOf(used))
        assertNull(StageProjection(labels, false, { it == "paint" }, { _, _ -> true }).execution(withUse)?.reports?.single()?.consumption)
        assertEquals(used, StageProjection(labels, true, { true }, { _, _ -> true }).execution(withUse)?.reports?.single())
    }

    @Test fun matchesOnlyOneKnownSectorAndKeepsUnmappedLegacyRoutesForUnrestrictedUsers() {
        assertEquals("paint", labels.resolve("  PINTURA "))
        assertNull(labels.resolve("Pré-pintura"))
        val ambiguous = StageSectors(listOf("paint" to "Pintura", "pintura" to "Outra operação"))
        assertNull(ambiguous.resolve("Pintura"))
        val legacy = work.copy(pieces = listOf(piece.copy(steps = listOf(paint.copy(name = "Etapa antiga")))), reports = listOf(report(1)))
        val filter = StageProjection(labels, true, { true }, { _, _ -> true })
        assertEquals(legacy, filter.execution(legacy))
    }
}
