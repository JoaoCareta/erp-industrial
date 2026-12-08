package erp

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.PieceInput
import erp.production.api.PieceProgress
import erp.production.api.ProtectedField
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageSectors
import erp.production.domain.ProductionView
import erp.production.domain.StageCommand
import erp.production.domain.StageProjection
import erp.production.domain.finishes
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

@Tag("unit")
class StageProjectionTest {
    private val ink = PieceInput(UUID.randomUUID(), "Pintura", Quantity.of("0.01".toBigDecimal()))

    private fun q(text: String) = Quantity.of(text.toBigDecimal())
    private val cut = StageProgress(0, "Corte", q("4"), q("2"))
    private val paint = StageProgress(1, "Pintura", q("2"), q("1"))
    private val assembly = StageProgress(2, "Montagem", q("1"), q("0"))
    private val piece = PieceProgress(0, "Roda", Quantity.of(6.toBigDecimal()), listOf(cut, paint, assembly))
    private fun report(step: Int) = StageReport(UUID.randomUUID(), 0, step, 1, null, "Pessoa de teste", Instant.EPOCH)
    private val work = Execution(
        UUID.randomUUID(), 7, "Carrinho", 6, 1, listOf(piece),
        listOf(
            MaterialProgress(UUID.randomUUID(), "MDF", "pl", q("1"), q("1"), q("0")),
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
        // Composição, 7.1: os insumos da peça (a tinta na pintura) são da OS inteira e saem da visão setorial.
        listOf(OrderPiece("Roda", 4, listOf("Corte", "Pintura"), inputs = listOf(ink)), OrderPiece("Eixo", 1, listOf("Corte"))),
        listOf(OrderMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "pl", q("1"), q("6"))),
        closureReason = "Concluída", output = output, status = OrderStatus.CLOSED,
        shortages = listOf(MaterialShortage(UUID.randomUUID(), "MDF", "pl", q("2"))),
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
                shortages = emptyList(),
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
        val used = report(1).copy(consumption = Consumption(UUID.randomUUID(), q("2")))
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

    private fun scope(unrestricted: Boolean, vararg sectors: String, field: (String, String?) -> Boolean = { _, _ -> true }) =
        RecordScope(GroupId("grupo"), unrestricted, sectors.toSet(), false, field)

    /** Volta ao 10/10, 4.10: a tela de produção monta o próprio recorte, e a chave desconhecida é recusada no domínio. */
    @Test fun aProductionViewProjectsItsFieldsAndWhoMayReport() {
        assertEquals(ProductionView.BOARD, ProductionView.parse("board"))
        assertEquals(ProductionView.ORDERS, ProductionView.parse("orders"))
        assertEquals("orders", ProductionView.ORDERS.toString())
        assertEquals("Tela de produção desconhecida", assertThrows<DomainError.Invalid> { ProductionView.parse("kanban") }.message)
        val painter = scope(false, "paint") { field, sector -> field == Permission.BOARD_COSTS.key && sector == "paint" }
        val board = ProductionView.BOARD.projection(labels, painter)
        assertTrue(board.permits("Pintura"))
        assertFalse(board.permits("Corte"))
        assertTrue(board.allowsField(ProtectedField.COSTS, "Pintura"))
        assertFalse(board.allowsField(ProtectedField.PRICES, "Pintura"))
        assertFalse(ProductionView.ORDERS.projection(labels, painter).allowsField(ProtectedField.COSTS, "Pintura"))
        assertFalse(ProductionView.ORDERS.projection(labels, painter).allowsField(ProtectedField.MARGIN, "Pintura"))
        val partial = ProductionView.BOARD.projection(labels, scope(true), scope(false, "paint"))
        assertEquals(listOf(false, null, false), requireNotNull(partial.execution(work)).pieces.single().steps.map { it.canReport })
        val whole = ProductionView.BOARD.projection(labels, scope(true), scope(true))
        assertEquals(listOf(null, null, null), requireNotNull(whole.execution(work)).pieces.single().steps.map { it.canReport })
        assertEquals(work, ProductionView.BOARD.projection(labels, scope(true)).execution(work))
    }

    /** Quem alcança só alguns setores aponta somente nas etapas desses setores, sem consumo de material da OS inteira. */
    @Test fun aPartialReporterReportsOnlyInItsSectorsAndWithoutConsumption() {
        val use = Consumption(UUID.randomUUID(), q("2"))
        fun command(piece: Int, step: Int, consumption: Consumption? = null) = StageCommand(piece, step, 1, consumption)
        val all = scope(true)
        val whole = ProductionView.BOARD.projection(labels, all, all)
        assertEquals("paint", whole.reportSector(order, command(0, 1), all, all))
        assertEquals("cut", whole.reportSector(order, command(1, 0, use), all, all))
        val missing = assertThrows<DomainError.Invalid> { whole.reportSector(order, command(0, 5), all, all) }
        assertEquals("Etapa ausente no roteiro da peça", missing.message)
        assertThrows<DomainError.Invalid> { whole.reportSector(order, command(9, 0), all, all) }
        val painter = scope(false, "paint")
        val partial = ProductionView.BOARD.projection(labels, all, painter)
        assertEquals("paint", partial.reportSector(order, command(0, 1), all, painter))
        assertThrows<DomainError.Forbidden> { partial.reportSector(order, command(0, 0), all, painter) }
        assertThrows<DomainError.Forbidden> { partial.reportSector(order, command(0, 1, use), all, painter) }
        assertThrows<DomainError.Forbidden> { partial.reportSector(order, command(0, 5), all, painter) }
        val cutter = scope(false, "cut")
        val reading = ProductionView.BOARD.projection(labels, cutter, all)
        assertEquals("cut", reading.reportSector(order, command(0, 0), cutter, all))
        assertThrows<DomainError.Forbidden> { reading.reportSector(order, command(0, 1), cutter, all) }
        assertThrows<DomainError.Forbidden> { reading.reportSector(order, command(0, 0, use), cutter, all) }
    }

    /** A raia Concluído recebe a peça na última etapa do roteiro inteiro, quando ela tem peças concluídas. */
    @Test fun aPieceFinishesOnTheLastStepOfTheWholeRouting() {
        val done = assembly.copy(completed = q("1"))
        assertTrue(piece.copy(steps = listOf(cut, paint, done)).finishes(done))
        assertFalse(piece.finishes(assembly))
        assertFalse(piece.finishes(paint))
        assertFalse(piece.copy(steps = listOf(cut, paint), includesLastStep = false).finishes(paint))
        assertTrue(piece.copy(steps = listOf(cut, done), includesLastStep = true).finishes(done))
    }
}
