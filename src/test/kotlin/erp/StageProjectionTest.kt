package erp

import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.PieceProgress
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
