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
import erp.production.domain.finishing
import erp.production.domain.ofReport
import erp.production.domain.responsible
import erp.production.domain.stageLanes
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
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
    private fun report(step: Int) = StageReport(UUID.randomUUID(), 0, step, 1, emptyList(), "Pessoa de teste", Instant.EPOCH)
    private val work = Execution(
        UUID.randomUUID(), 7, "Carrinho", 6, 1, listOf(piece),
        listOf(
            MaterialProgress(UUID.randomUUID(), "MDF", "pl", q("1"), q("1"), q("0")),
        ),
        listOf(report(0), report(1)), productId = UUID.randomUUID(),
    )
    private val labels = StageSectors(listOf("cut" to "Corte", "paint" to "Pintura", "assm" to "Montagem"))

    /**
     * Dia na fábrica, A2-15: o estorno vale no setor da etapa do apontamento, visto no Kanban antes de Ordens; quem não vê
     * a etapa em nenhuma das duas telas, e o apontamento ou a etapa que a OS não tem, dão a OS como ausente.
     */
    @Test fun theReversalFollowsTheSectorOfTheReportedStep() {
        fun scope(vararg sectors: String) = RecordScope(GroupId("grupo"), false, sectors.toSet(), false, fieldPermission = { _, _ -> true })
        assertEquals(ProductionView.BOARD, ProductionView.reversal(scope("paint"), scope("paint"), "paint"))
        assertEquals(ProductionView.ORDERS, ProductionView.reversal(scope("cut"), scope("paint"), "paint"))
        assertThrows<DomainError.NotFound> { ProductionView.reversal(scope("cut"), scope("cut"), "paint") }
        fun reported(piece: Int, step: Int) = StageReport(UUID.randomUUID(), piece, step, 1, emptyList(), "Ana", Instant.EPOCH)
        val reports = listOf(reported(0, 1), reported(5, 0), reported(0, 9))
        assertEquals("paint", labels.ofReport(order, reports, reports[0].requestId))
        for (missing in reports.drop(1).map { it.requestId } + UUID.randomUUID()) {
            assertThrows<DomainError.NotFound> { labels.ofReport(order, reports, missing) }
        }
    }

    /** O "Responsável" da prévia é o autor do apontamento mais recente da etapa que não foi estornado. */
    @Test fun theResponsibleIsTheLatestReportThatWasNotReversed() {
        val reversed = report(0).copy(actor = "Estornado", reversed = true)
        val history = work.copy(reports = listOf(reversed, report(0).copy(actor = "Ana"), report(1)))
        assertEquals("Ana", history.responsible(0, 0))
        assertNull(work.copy(reports = listOf(reversed)).responsible(0, 0))
        assertNull(history.responsible(0, 2))
    }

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
        assertTrue(filter.inSector("Pintura", null) { it == "paint" })
        assertFalse(filter.inSector("Pintura", null) { it == "cut" })
        assertFalse(filter.inSector("Sem setor correspondente", null) { true })
    }

    @Test fun removesUnknownAndAmbiguousStepsAndOrphanReports() {
        val scoped = StageProjection(labels, false, { it == "paint" }, { _, _ -> true }, mayReport = { false })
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
        listOf(
            OrderPiece("Roda", 4, listOf(RouteStep("Corte"), RouteStep("Pintura")), inputs = listOf(ink)),
            OrderPiece("Eixo", 1, listOf(RouteStep("Corte"))),
        ),
        listOf(OrderMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "pl", q("1"), q("6"))),
        closureReason = "Concluída", output = output, status = OrderStatus.CLOSED,
        shortages = listOf(MaterialShortage(UUID.randomUUID(), "MDF", "pl", q("2"))),
    )

    @Test fun sectorialOrdersKeepOnlyPermittedStepsAndLeaveOrderWideDataOut() {
        val costs = { key: ProtectedField, sector: String? -> key == ProtectedField.COSTS && sector == null }
        val painter = StageProjection(labels, false, { it == "paint" }, costs)
        assertEquals(
            order.copy(
                pieces = listOf(OrderPiece("Roda", 4, listOf(RouteStep("Pintura")))),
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
        assertTrue(painter.allowsField(ProtectedField.COSTS, "Etapa sem setor", null))
        assertFalse(painter.allowsField(ProtectedField.COSTS, "Pintura", null))
    }

    @Test fun onlyTheWholeUnitSeesMaterialConsumption() {
        val used = report(1).copy(consumption = listOf(Consumption(UUID.randomUUID(), q("2"))))
        val withUse = work.copy(reports = listOf(used))
        val hidden = StageProjection(labels, false, { it == "paint" }, { _, _ -> true }).execution(withUse)
        assertEquals(emptyList<Consumption>(), hidden?.reports?.single()?.consumption)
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
        RecordScope(GroupId("grupo"), unrestricted, sectors.toSet(), false, fieldPermission = field)

    /** Volta ao 10/10, 4.10: a tela de produção monta o próprio recorte, e a chave desconhecida é recusada no domínio. */
    @Test fun aProductionViewProjectsItsFieldsAndWhoMayReport() {
        assertEquals(ProductionView.BOARD, ProductionView.parse("board"))
        assertEquals(ProductionView.ORDERS, ProductionView.parse("orders"))
        assertEquals("orders", ProductionView.ORDERS.toString())
        assertEquals("Tela de produção desconhecida", assertThrows<DomainError.Invalid> { ProductionView.parse("kanban") }.message)
        val painter = scope(false, "paint") { field, sector -> field == Permission.BOARD_COSTS.key && sector == "paint" }
        val board = ProductionView.BOARD.projection(labels, painter)
        assertTrue(board.permits("Pintura", null))
        assertFalse(board.permits("Corte", null))
        assertTrue(board.allowsField(ProtectedField.COSTS, "Pintura", null))
        assertFalse(board.allowsField(ProtectedField.PRICES, "Pintura", null))
        assertFalse(ProductionView.ORDERS.projection(labels, painter).allowsField(ProtectedField.COSTS, "Pintura", null))
        assertFalse(ProductionView.ORDERS.projection(labels, painter).allowsField(ProtectedField.MARGIN, "Pintura", null))
        val partial = ProductionView.BOARD.projection(labels, scope(true), scope(false, "paint"))
        assertEquals(listOf(false, null, false), requireNotNull(partial.execution(work)).pieces.single().steps.map { it.canReport })
        val whole = ProductionView.BOARD.projection(labels, scope(true), scope(true))
        assertEquals(listOf(null, null, null), requireNotNull(whole.execution(work)).pieces.single().steps.map { it.canReport })
        assertEquals(work, ProductionView.BOARD.projection(labels, scope(true)).execution(work))
    }

    /** O previsto do Kanban só sai da etapa que a pessoa vê: a do seu setor, pelos índices originais da OS inteira. */
    @Test fun thePlannedIsReadOnlyFromAVisibleStep() {
        val painter = ProductionView.BOARD.projection(labels, scope(false, "paint"))
        assertEquals(RouteStep("Pintura"), painter.step(order, 0, 1))
        assertNull(painter.step(order, 0, 0))
        assertNull(painter.step(order, 0, 5))
        assertNull(painter.step(order, 9, 0))
        assertEquals(RouteStep("Corte"), ProductionView.BOARD.projection(labels, scope(true)).step(order, 1, 0))
    }

    /** Quem alcança só alguns setores aponta somente nas etapas desses setores; o material da etapa ele confere no serviço. */
    @Test fun aPartialReporterReportsOnlyInItsSectors() {
        val use = Consumption(UUID.randomUUID(), q("2"))
        fun command(piece: Int, step: Int, consumption: Consumption? = null) = StageCommand(piece, step, 1, listOfNotNull(consumption))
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
        assertEquals("paint", partial.reportSector(order, command(0, 1, use), all, painter))
        assertThrows<DomainError.Forbidden> { partial.reportSector(order, command(0, 5), all, painter) }
        val cutter = scope(false, "cut")
        val reading = ProductionView.BOARD.projection(labels, cutter, all)
        assertEquals("cut", reading.reportSector(order, command(0, 0), cutter, all))
        assertThrows<DomainError.Forbidden> { reading.reportSector(order, command(0, 1), cutter, all) }
        assertEquals("cut", reading.reportSector(order, command(0, 0, use), cutter, all))
    }

    /** A raia Concluído recebe a última etapa do trecho que fecha a OS: as peças inteiras à vista ou, havendo, o roteiro do produto. */
    @Test fun aPieceFinishesOnTheLastStepOfTheWholeRouting() {
        val done = assembly.copy(completed = q("1"))
        fun finished(vararg pieces: PieceProgress) = work.copy(pieces = pieces.toList()).finishing().map { it.second }
        assertEquals(listOf(done), finished(piece.copy(steps = listOf(cut, paint, done))))
        assertEquals(emptyList<StageProgress>(), finished(piece))
        assertEquals(emptyList<StageProgress>(), finished(piece.copy(steps = listOf(cut, paint), includesLastStep = false)))
        assertEquals(listOf(done), finished(piece.copy(steps = listOf(cut, done), includesLastStep = true)))
        val packed = StageProgress(0, "Embalagem", q("1"), q("2"))
        val product = PieceProgress(1, "Carrinho", q("6"), listOf(packed), product = true)
        assertEquals(listOf(packed), finished(piece.copy(steps = listOf(cut, done)), product))
        assertEquals(emptyList<StageProgress>(), finished(piece.copy(steps = listOf(cut, done)), product.copy(steps = emptyList())))
    }

    private val machining = StageSectors(listOf("cut" to "Corte", "usinagem" to "Usinagem"))
    private val drilling = StageProgress(0, "Furação", q("4"), q("0"), sectorId = "usinagem")
    private fun routed(vararg steps: RouteStep) = order.copy(pieces = listOf(OrderPiece("Roda", 4, steps.toList())))

    /** Etapas 6: o setor gravado na etapa decide quem a vê e aponta, mesmo com um nome diferente do setor. */
    @Test fun recordedSectorWinsOverTheName() {
        assertEquals("usinagem", machining.resolve("Corte", "usinagem"))
        assertTrue(machining.allows("Furação", "usinagem") { it == "usinagem" })
        val machinist = scope(false, "usinagem")
        val board = ProductionView.BOARD.projection(machining, machinist, machinist)
        val alone = work.copy(pieces = listOf(piece.copy(steps = listOf(drilling))), reports = emptyList())
        val visible = requireNotNull(board.execution(alone))
        assertEquals(listOf(drilling), visible.pieces.single().steps)
        val command = StageCommand(0, 0, 1, emptyList())
        assertEquals("usinagem", board.reportSector(routed(RouteStep("Furação", "usinagem")), command, machinist, machinist))
        assertThrows<DomainError.Forbidden> { board.reportSector(routed(RouteStep("Usinagem", "cut")), command, machinist, machinist) }
        assertTrue(board.allowsField(ProtectedField.COSTS, "Furação", "usinagem"))
        assertFalse(board.allowsField(ProtectedField.COSTS, "Usinagem", "cut"))
    }

    /** Etapas 6: o setor gravado que a fábrica não tem mais cai na regra do nome, e quem via a etapa continua vendo. */
    @Test fun unknownSectorFallsBackToTheName() {
        assertEquals("cut", machining.resolve("Corte", "apagado"))
        val cutter = scope(false, "cut")
        val board = ProductionView.BOARD.projection(machining, cutter, cutter)
        assertTrue(board.permits("Corte", "apagado"))
        assertEquals("cut", board.reportSector(routed(RouteStep("Corte", "apagado")), StageCommand(0, 0, 1, emptyList()), cutter, cutter))
    }

    /** Etapas 6: sem setor conhecido e sem nome que case, só quem tem a fábrica inteira vê e aponta a etapa. */
    @Test fun unknownSectorAndWithoutMatchOnlyWholePlantSees() {
        assertNull(machining.resolve("Furação", "apagado"))
        val lost = drilling.copy(sectorId = "apagado")
        val alone = work.copy(pieces = listOf(piece.copy(steps = listOf(lost))), reports = emptyList())
        val cutter = scope(false, "cut", "usinagem")
        assertNull(ProductionView.BOARD.projection(machining, cutter, cutter).execution(alone))
        val all = scope(true)
        val whole = ProductionView.BOARD.projection(machining, all, all)
        assertEquals(alone, whole.execution(alone))
        val order = routed(RouteStep("Furação", "apagado"))
        val command = StageCommand(0, 0, 1, emptyList())
        assertNull(whole.reportSector(order, command, all, all))
        assertThrows<DomainError.Forbidden> {
            ProductionView.BOARD.projection(machining, all, cutter).reportSector(order, command, all, cutter)
        }
    }

    /** Etapas 6: o roteiro do produto é filtrado e apontado pelo setor como as etapas das peças, no índice depois das peças. */
    @Test fun productStepsAreFilteredAndReportedLikeAnyOther() {
        val packing = StageSectors(listOf("cut" to "Corte", "pack" to "Embalagem"))
        val withProduct = order.copy(productSteps = listOf(RouteStep("Limpeza", "pack"), RouteStep("Embalagem")))
        val packer = scope(false, "pack")
        val board = ProductionView.BOARD.projection(packing, packer, packer)
        assertEquals(
            withProduct.copy(
                pieces = emptyList(),
                materials = emptyList(),
                closureReason = null,
                output = null,
                partial = true,
                shortages = emptyList(),
            ),
            board.order(withProduct),
        )
        assertEquals(emptyList<RouteStep>(), ProductionView.BOARD.projection(packing, scope(false, "cut")).order(withProduct)?.productSteps)
        assertEquals("pack", board.reportSector(withProduct, StageCommand(2, 0, 1, emptyList()), packer, packer))
        assertEquals("pack", board.reportSector(withProduct, StageCommand(2, 1, 1, emptyList()), packer, packer))
        assertThrows<DomainError.Forbidden> { board.reportSector(withProduct, StageCommand(2, 2, 1, emptyList()), packer, packer) }
        val all = scope(true)
        val whole = ProductionView.BOARD.projection(packing, all, all)
        assertThrows<DomainError.Invalid> { whole.reportSector(order, StageCommand(2, 0, 1, emptyList()), all, all) }
        assertEquals(withProduct.copy(canSeeInternalCosts = true), whole.order(withProduct))
        assertNull(ProductionView.BOARD.projection(packing, scope(false, "outro")).order(withProduct))
    }

    /** Etapas 6: o recorte guarda o trecho do produto, mesmo vazio, para que as peças nunca voltem à raia Concluído. */
    @Test fun sectorialExecutionKeepsTheProductSegment() {
        val clean = StageProgress(0, "Limpeza", q("2"), q("1"), sectorId = "pack")
        val packed = StageProgress(1, "Embalagem", q("1"), q("1"))
        val product = PieceProgress(1, "Carrinho", q("6"), listOf(clean, packed), product = true)
        val both = work.copy(pieces = listOf(piece.copy(steps = listOf(cut, assembly.copy(completed = q("1")))), product))
        val packing = StageSectors(listOf("cut" to "Corte", "pack" to "Embalagem", "assm" to "Montagem"))
        val cutter = ProductionView.BOARD.projection(packing, scope(false, "assm"))
        val cut = requireNotNull(cutter.execution(both))
        assertEquals(listOf(false, true), cut.pieces.map { it.product })
        assertEquals(emptyList<StageProgress>(), cut.pieces.last().steps)
        assertEquals(emptyList<Pair<PieceProgress, StageProgress>>(), cut.finishing())
        val packer = requireNotNull(ProductionView.BOARD.projection(packing, scope(false, "pack")).execution(both))
        assertEquals(listOf(true), packer.pieces.map { it.product })
        assertEquals(listOf(clean, packed), packer.pieces.single().steps)
        assertEquals(listOf(packed), packer.finishing().map { it.second })
        assertNull(ProductionView.BOARD.projection(packing, scope(false, "outro")).execution(both))
    }

    /** Etapas 8: a prévia do Kanban separa a raia do produto da raia de peça com o mesmo nome e a põe depois das peças. */
    @Test fun productLanesFollowThePieceLanesEvenWithTheSameName() {
        val packing = StageProgress(0, "Montagem", q("1"), q("0"))
        val product = PieceProgress(1, "Carrinho", q("6"), listOf(packing), product = true)
        val other = work.copy(pieces = listOf(piece.copy(steps = listOf(cut))))
        val lanes = listOf(work.copy(pieces = listOf(product, piece)), other).stageLanes()
        assertEquals(listOf("Corte", "Pintura", "Montagem", "Montagem"), lanes.map { it.first().third.name })
        assertEquals(listOf(false, false, false, true), lanes.map { it.first().second.product })
        assertEquals(2, lanes.first().size)
        assertEquals(listOf(packing), lanes.last().map { it.third })
    }
}
