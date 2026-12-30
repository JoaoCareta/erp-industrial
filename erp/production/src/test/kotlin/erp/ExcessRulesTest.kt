package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.api.StageCard
import erp.production.domain.ExcessDestination
import erp.production.domain.ExcessDestination.NEXT
import erp.production.domain.ExcessDestination.STOCK
import erp.production.domain.MaterialUse
import erp.production.domain.PlannedMaterials
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/**
 * Excedente (Decisões 1 e 2 do plano do estoque de peças): a OS de 100 Painéis corta, dobra e pinta. O Corte leva a placa (10
 * peças por placa, 1 placa por corte) e 0,10 L de tinta por peça; a Dobra, 0,5 g de cola por peça; a Pintura, 0,2 L de verniz
 * por kit (material da etapa). O excedente é trilha paralela ao lote: só existe depois do lote e nunca vira kit.
 */
@Tag("unit")
class ExcessRulesTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val plate = OrderMaterial(UUID.randomUUID(), "Placa", UUID.randomUUID(), "PL", q("0.1"), q("10"))
    private val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("0.1"), q("10"))
    private val glue = OrderMaterial(UUID.randomUUID(), "Cola", UUID.randomUUID(), "G", q("0.5"), q("50"))
    private val varnish = OrderMaterial(UUID.randomUUID(), "Verniz", UUID.randomUUID(), "L", q("0.2"), q("20"))
    private val panel = OrderPiece(
        "Painel",
        1,
        listOf(RouteStep("Corte"), RouteStep("Dobra"), RouteStep("Pintura", parameters = listOf(uses(varnish, "0.2")))),
        inputs = listOf(
            PieceInput(plate.materialId, "Corte", piecesPerPlate = 10, platesPerCut = 1),
            PieceInput(paint.materialId, "Corte", q("0.1")),
            PieceInput(glue.materialId, "Dobra", q("0.5")),
        ),
    )
    private val order = ProductionOrder(
        UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel", 1, 100, now, now, listOf(panel),
        listOf(plate, paint, glue, varnish),
    )

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun uses(material: OrderMaterial, perKit: String) = StepParameter(
        ParameterKind.MATERIAL,
        material.name,
        materialId = material.materialId,
        unitId = material.unitId,
        quantity = perKit.toBigDecimal(),
    )

    private fun report(step: Int, done: Int, excess: Int = 0, to: ExcessDestination? = null, piece: Int = 0, lost: Int = 0) =
        StageReport(UUID.randomUUID(), piece, step, done, emptyList(), "Ana", now, lost, excess = excess, excessTo = to)

    private fun command(step: Int, done: Int, lost: Int = 0, excess: Int = 0, excessLost: Int = 0, to: ExcessDestination? = null) =
        StageCommand(0, step, done, lost = lost, excess = excess, excessLost = excessLost, excessTo = to)

    private fun accepts(command: StageCommand, reports: List<StageReport> = emptyList(), on: ProductionOrder = order) =
        RoutingProgress.accepts(on.inWork(), RoutingProgress.of(on.inWork(), reports), UUID.randomUUID(), command)

    private fun refusal(command: StageCommand, reports: List<StageReport> = emptyList(), on: ProductionOrder = order) =
        assertThrows<DomainError.Conflict> { accepts(command, reports, on) }.message

    private val cut = report(0, 100, excess = 5, to = NEXT)

    @Test fun firstStepAcceptsExcessOnlyAfterTheLot() {
        val over = "Excedente acima do lote da peça (100)"
        assertTrue(accepts(command(0, 100, excess = 5, to = NEXT)))
        assertTrue(accepts(command(0, 100, excess = 98, excessLost = 2, to = STOCK)))
        assertEquals("$over: ainda cabem 100 peças nesta OS", refusal(command(0, 100, excess = 99, excessLost = 2, to = STOCK)))
        assertEquals("Aponte o lote da etapa antes do excedente", refusal(command(0, 50, excess = 5, to = NEXT)))
        assertEquals("$over: ainda cabem 100 peças nesta OS", refusal(command(0, 100, excess = 101, to = NEXT)))
        val pairs = order.copy(pieces = listOf(panel.copy(perKit = 2)))
        assertTrue(accepts(command(0, 200, excess = 200, to = NEXT), on = pairs))
        val overPairs = "Excedente acima do lote da peça (200): ainda cabem 200 peças nesta OS"
        assertEquals(overPairs, refusal(command(0, 200, excess = 201, to = NEXT), on = pairs))
        assertTrue(accepts(command(0, 0, excess = 5, to = NEXT), listOf(report(0, 100))))
    }

    /**
     * Decisão de 30/12/2026: o excedente da OS inteira vai até um lote. No lote de 10, depois de 6 o segundo leva até 4, com as
     * perdidas contadas; a recusa diz quanto cabe. Estornado o de 6, o lote volta a caber. A OS que já passou de um lote antes
     * da regra não recebe mais nenhum.
     */
    @Test fun theExcessOfAllReportsStaysWithinOneLot() {
        val ten = order.copy(quantity = 10)
        val lot = report(0, 10)
        val six = report(0, 0, excess = 6, to = STOCK)
        val over = "Excedente acima do lote da peça (10)"
        for (beyond in listOf(command(0, 0, excess = 5, to = STOCK), command(0, 0, excess = 4, excessLost = 1, to = NEXT))) {
            assertEquals("$over: ainda cabem 4 peças nesta OS", refusal(beyond, listOf(six, lot), ten))
        }
        assertTrue(accepts(command(0, 0, excess = 4, to = STOCK), listOf(six, lot), ten))
        val lost = report(0, 0).copy(excessLost = 3)
        assertEquals("$over: ainda cabe 1 peça nesta OS", refusal(command(0, 0, excessLost = 2), listOf(lost, six, lot), ten))
        val full = List(2) { report(0, 0, excess = 7, to = STOCK) } + lot
        assertEquals("$over: já não cabe nenhuma peça nesta OS", refusal(command(0, 0, excess = 1, to = STOCK), full, ten))
        assertTrue(accepts(command(0, 0, excess = 10, to = STOCK), listOf(six.copy(reversed = true), lot), ten))
    }

    /**
     * Revisão da Task 9 (I1): as peças boas completam o lote antes do excedente em toda etapa, inclusive a primeira; a perda de
     * um apontamento com excedente é do excedente. Lote 100, 105 boas e 3 perdidas no corte: lote 100, excedente 5 e 3 perdidas
     * do excedente, e a OS fecha os 100 kits. Só a perda que passa do excedente fica com o lote (98 boas e 4 perdidas: lote 98 +
     * 2 perdidas, 2 perdidas do excedente).
     */
    @Test fun goodPiecesCompleteTheLotBeforeTheExcess() {
        assertTrue(accepts(command(0, 100, excess = 5, excessLost = 3, to = NEXT)))
        assertTrue(accepts(command(0, 98, lost = 2, excessLost = 2)))
        val goodFirst = "As peças boas completam o lote antes do excedente"
        assertEquals(goodFirst, refusal(command(0, 97, lost = 3, excess = 8, to = NEXT)))
        assertEquals(goodFirst, refusal(command(1, 98, lost = 2, excess = 3, to = NEXT), listOf(cut)))
        val cutWithLoss = report(0, 100, excess = 5, to = NEXT).copy(excessLost = 3)
        val steps = RoutingProgress.of(order.inWork(), listOf(cutWithLoss)).pieces.single().steps
        assertEquals(listOf(q("100"), q("5")), listOf(steps[1].available, steps[1].excess))
        assertEquals(q("0"), steps[0].available)
        // O material das 3 perdidas conta como consumido: 108 peças × 0,10 L de tinta; a placa, pelos 11 cortes das 108.
        val used = planned(command(0, 100, excess = 5, excessLost = 3, to = NEXT))
        assertEquals(mapOf(plate.materialId to "11", paint.materialId to "10.8"), used)
    }

    @Test fun excessFollowsWhenAskedAndTheCardShowsIt() {
        val work = RoutingProgress.of(order.inWork(), listOf(cut))
        val bend = work.pieces.single().steps[1]
        assertEquals(listOf(q("100"), q("5")), listOf(bend.available, bend.excess))
        assertEquals(Quantity.ZERO, work.pieces.single().steps[0].excess)
        val card = RoutingProgress.columns(listOf(work)).first { it.stage == "Dobra" }.cards.single()
        assertEquals(StageCard(order.id, 3, 0, "Painel", 1, q("100"), excess = q("5")), card)
    }

    /** Só o excedente na etapa ainda gera cartão, com o lote zerado; o cartão final não leva excedente. */
    @Test fun aStepWithOnlyExcessStillHasACard() {
        val work = RoutingProgress.of(order.inWork(), listOf(cut, report(1, 100)))
        val card = RoutingProgress.columns(listOf(work)).first { it.stage == "Dobra" }.cards.single()
        assertEquals(listOf(Quantity.ZERO, q("5")), listOf(card.quantity, card.excess))
        val final = RoutingProgress.columns(listOf(RoutingProgress.of(order.inWork(), listOf(cut, report(1, 100), report(2, 100)))))
        assertEquals(listOf(q("100") to Quantity.ZERO), final.last().cards.map { it.quantity to it.excess })
    }

    @Test fun lotIsConsumedBeforeTheExcessAndLossesWork() {
        assertTrue(accepts(command(1, 100, excess = 2, excessLost = 3, to = NEXT), listOf(cut)))
        assertEquals("Aponte o lote da etapa antes do excedente", refusal(command(1, 97, excess = 3, to = NEXT), listOf(cut)))
        assertEquals(
            "Excedente acima do disponível nesta etapa (5)",
            refusal(command(1, 100, excess = 5, excessLost = 1, to = NEXT), listOf(cut)),
        )
        assertTrue(accepts(command(1, 100, excessLost = 5), listOf(cut)))
        val bent = report(1, 100, excess = 4, to = NEXT).copy(excessLost = 1)
        val steps = RoutingProgress.of(order.inWork(), listOf(cut, bent)).pieces.single().steps
        assertEquals(listOf(Quantity.ZERO, q("4")), steps.drop(1).map { it.excess })
    }

    @Test fun excessSentToStockLeavesTheRoute() {
        val toStock = command(0, 100, excess = 5, to = STOCK)
        assertTrue(accepts(toStock))
        assertTrue(RoutingProgress.excessStock(order, toStock))
        assertFalse(RoutingProgress.excessStock(order, command(0, 100, excess = 5, to = NEXT)))
        assertFalse(RoutingProgress.excessStock(order, command(0, 100, to = STOCK)))
        val stocked = RoutingProgress.of(order.inWork(), listOf(report(0, 100, excess = 5, to = STOCK)))
        assertEquals(Quantity.ZERO, stocked.pieces.single().steps[1].excess)
    }

    private val bentWithExcess = listOf(cut, report(1, 100, excess = 5, to = NEXT))

    @Test fun lastStepExcessAlwaysGoesToStock() {
        assertTrue(accepts(command(2, 100, excess = 3), bentWithExcess))
        assertTrue(RoutingProgress.excessStock(order, command(2, 100, excess = 3)))
        assertTrue(accepts(command(2, 100, excess = 3, to = STOCK), bentWithExcess))
        assertEquals("Na última etapa o excedente vai para o estoque", refusal(command(2, 100, excess = 3, to = NEXT), bentWithExcess))
        assertFalse(RoutingProgress.excessStock(order, command(2, 100)))
    }

    /** A OS de produto intermediário produz o próprio produto intermediário, cuja peça (uma por unidade) não é cadastrada. */
    private val intermediateProduct = order.copy(output = OrderOutput(order.productId, "PN", "Painel", UUID.randomUUID(), "un"))

    /**
     * Produto com saída: a OS é de intermediário, mas a peça é cadastrada, e o excedente segue a rota da peça, como no kit
     * (estoque de peças em qualquer etapa); a conferência não o conta. A peça sem etapas não quebra a conta.
     */
    @Test fun aProductWithOutputRoutesItsExcessByThePart() {
        val withOutput = order.copy(output = OrderOutput(UUID.randomUUID(), "INT", "Intermediário", UUID.randomUUID(), "un"))
        assertTrue(accepts(command(0, 100, excess = 5, to = STOCK), on = withOutput))
        assertTrue(RoutingProgress.excessStock(withOutput, command(0, 100, excess = 5, to = STOCK)))
        assertTrue(RoutingProgress.excessStock(withOutput, command(2, 100, excess = 3)))
        val ready = bentWithExcess + report(2, 100, excess = 3)
        assertEquals(0L, RoutingProgress.readyExcess(withOutput.inWork(), ready))
        val stepless = withOutput.copy(pieces = listOf(panel, panel.copy(steps = emptyList())))
        assertEquals(0L, RoutingProgress.readyExcess(stepless.inWork(), ready))
        assertEquals(0L, RoutingProgress.readyExcess(intermediateProduct.copy(pieces = stepless.pieces).inWork(), ready))
    }

    /**
     * Produto intermediário: não há estoque de produto intermediário pela metade, então no meio do roteiro o excedente só segue. Pronto, na última
     * etapa, ele entra pela conferência no estoque do próprio produto intermediário, nunca no de peças.
     */
    @Test fun intermediateExcessGoesToStockOnlyReady() {
        val intermediate = intermediateProduct
        // A tela só oferece "segue" no meio do roteiro da OS de produto intermediário: a execução diz que ela é de produto intermediário.
        assertTrue(RoutingProgress.of(intermediate.inWork(), emptyList()).intermediateProduct)
        assertFalse(RoutingProgress.of(order.inWork(), emptyList()).intermediateProduct)
        val middle = refusal(command(0, 100, excess = 5, to = STOCK), on = intermediate)
        assertEquals("O excedente do produto intermediário só vai ao estoque pronto", middle)
        assertTrue(accepts(command(0, 100, excess = 5, to = NEXT), on = intermediate))
        assertTrue(accepts(command(2, 100, excess = 3), bentWithExcess, intermediate))
        assertTrue(accepts(command(2, 100, excess = 3, to = STOCK), bentWithExcess, intermediate))
        assertFalse(RoutingProgress.excessStock(intermediate, command(2, 100, excess = 3)))
        val ready = bentWithExcess + report(2, 100, excess = 3)
        assertEquals(100L, RoutingProgress.finished(intermediate.inWork(), ready))
        assertEquals(3L, RoutingProgress.readyExcess(intermediate.inWork(), ready))
        assertEquals(0L, RoutingProgress.readyExcess(order.inWork(), ready))
        assertEquals(0L, RoutingProgress.readyExcess(intermediate.inWork(), bentWithExcess))
        // O estorno conta o excedente pronto que fica: 99 do lote e 3 de excedente já conferidos seguram o estorno do último.
        val newest = report(2, 1)
        val recorded = listOf(newest, report(2, 99, excess = 3)) + bentWithExcess.reversed()
        fun reverses(checked: Long) =
            RoutingProgress.acceptsReversal(intermediate.inWork(), recorded, emptyMap(), UUID.randomUUID(), newest.requestId) {
                it - checked
            }
        assertTrue(reverses(102))
        assertEquals("As peças deste apontamento já seguiram no roteiro", assertThrows<DomainError.Conflict> { reverses(103) }.message)
    }

    @Test fun askMustBeAnsweredBeforeTheLastStep() {
        assertEquals("Escolha se o excedente segue para a próxima etapa ou vai para o estoque", refusal(command(0, 100, excess = 5)))
        assertEquals(
            "Escolha se o excedente segue para a próxima etapa ou vai para o estoque",
            refusal(command(1, 100, excess = 5), listOf(cut)),
        )
        assertTrue(accepts(command(1, 100, excessLost = 5), listOf(cut)))
        assertFalse(RoutingProgress.excessStock(order, command(1, 0, excess = 2)))
    }

    /** Peça A (2 por kit, Corte e Pintura) e B (1 por kit, Pintura) de 10 kits; o kit passa por Limpeza e Embalagem. */
    @Test fun excessNeverBecomesKits() {
        val kit = order.copy(
            quantity = 10,
            pieces = listOf(
                OrderPiece("A", 2, listOf(RouteStep("Corte"), RouteStep("Pintura", "s1"))),
                OrderPiece("B", 1, listOf(RouteStep("Pintura", "s2"))),
            ),
            productSteps = listOf(RouteStep("Limpeza", "s3"), RouteStep("Embalagem")),
            materials = emptyList(),
        )
        val excess = listOf(
            report(0, 20, excess = 6, to = NEXT),
            report(1, 20, excess = 6),
            report(0, 10, excess = 3, piece = 1),
            report(0, 4, piece = 2),
        )
        val plain = listOf(report(0, 20), report(1, 20), report(0, 10, piece = 1), report(0, 4, piece = 2))
        assertEquals(q("6"), RoutingProgress.of(kit.inWork(), excess.take(1)).pieces[0].steps[1].excess)
        assertEquals(RoutingProgress.finished(kit.inWork(), plain), RoutingProgress.finished(kit.inWork(), excess))
        val loose = kit.copy(productSteps = emptyList())
        assertEquals(10L, RoutingProgress.finished(loose.inWork(), excess.take(3)))
        fun columns(reports: List<StageReport>) = RoutingProgress.columns(listOf(RoutingProgress.of(kit.inWork(), reports)))
        assertEquals(columns(plain), columns(excess))
        assertEquals(q("6"), RoutingProgress.of(kit.inWork(), excess).pieces.last().steps[0].available)
    }

    @Test fun productRouteRefusesExcess() {
        val kit = order.copy(productSteps = listOf(RouteStep("Embalagem")))
        val pieces = listOf(report(0, 100), report(1, 100), report(2, 100))
        assertEquals("O roteiro do produto não aceita excedente", refusal(StageCommand(1, 0, 100, excess = 1), pieces, kit))
        assertEquals("O roteiro do produto não aceita excedente", refusal(StageCommand(1, 0, 100, excessLost = 1), pieces, kit))
        assertTrue(accepts(StageCommand(1, 0, 100), pieces, kit))
    }

    @Test fun emptyReportsAreInvalid() {
        for (wrong in listOf(command(0, 0), command(0, 100, excess = -1, to = NEXT), command(0, 100, excessLost = -1))) {
            assertThrows<DomainError.Invalid> { accepts(wrong) }
        }
        assertTrue(accepts(command(1, 0, excessLost = 1), listOf(cut, report(1, 100))))
    }

    /** Sem insumos, o previsto é vazio e a repetição compara só as peças. */
    @Test fun replayComparesTheExcess() {
        val bare = order.copy(pieces = listOf(panel.copy(inputs = emptyList())))
        val before = RoutingProgress.of(bare.inWork(), listOf(cut))
        assertFalse(RoutingProgress.accepts(bare.inWork(), before, cut.requestId, command(0, 100, excess = 5, to = NEXT)))
        val others = listOf(
            command(0, 100, excess = 5, to = STOCK),
            command(0, 100, excess = 4, to = NEXT),
            command(0, 100, excess = 5, excessLost = 1, to = NEXT),
        )
        for (other in others) {
            val message =
                assertThrows<DomainError.Conflict> { RoutingProgress.accepts(bare.inWork(), before, cut.requestId, other) }.message
            assertEquals("Chave de apontamento reutilizada com outros dados", message)
        }
    }

    private fun reverses(target: StageReport, reports: List<StageReport>) =
        RoutingProgress.acceptsReversal(order.inWork(), reports, emptyMap(), UUID.randomUUID(), target.requestId) { it }

    private fun reversal(target: StageReport, reports: List<StageReport>) =
        assertThrows<DomainError.Conflict> { reverses(target, reports) }.message

    @Test fun reversalRefusesWhenTheExcessAlreadyFollowed() {
        assertEquals("As peças deste apontamento já seguiram no roteiro", reversal(cut, bentWithExcess.reversed()))
        // Só o excedente seguiu: o lote da Dobra continua coberto, e o estorno do Corte do excedente é recusado.
        val lot = report(0, 100)
        val extra = report(0, 0, excess = 5, to = NEXT)
        val bent = report(1, 100, excess = 5, to = NEXT)
        assertEquals("As peças deste apontamento já seguiram no roteiro", reversal(extra, listOf(bent, extra, lot)))
        assertTrue(reverses(extra, listOf(report(1, 100), extra, lot)))
        assertTrue(reverses(bent, listOf(bent, extra, lot)))
        // Na mesma etapa, o estorno segue do mais novo para o mais antigo também com excedente (revisão final da Economia, I1).
        assertEquals("Estorne antes os apontamentos mais recentes desta etapa", reversal(lot, listOf(extra, lot)))
        assertTrue(reverses(lot, listOf(extra.copy(reversed = true), lot)))
    }

    private fun planned(command: StageCommand, reports: List<StageReport> = emptyList(), on: ProductionOrder = order) =
        MaterialUse.planned(on.inWork(), reports, command).mapValues { (_, amount) -> amount.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    /**
     * Terceiro dia, Q2-03: a placa conta lote + excedente pelo corte inteiro; o que cabe na sobra do último corte não pede placa
     * (100 + 5 a 10 por placa: 11 placas; 95 + 5: 10, a sobra cobre).
     */
    @Test fun theExcessPaysTheCutTheLeftoverDoesNotCover() {
        assertEquals(mapOf(plate.materialId to "11", paint.materialId to "10.5"), planned(command(0, 100, excess = 5, to = NEXT)))
        assertEquals(
            mapOf(plate.materialId to "1", paint.materialId to "0.5"),
            planned(command(0, 0, excess = 5, to = NEXT), listOf(report(0, 100))),
        )
        val short = order.copy(quantity = 95)
        assertEquals(mapOf(plate.materialId to "10", paint.materialId to "10"), planned(command(0, 95, excess = 5, to = NEXT), on = short))
        assertEquals(mapOf(glue.materialId to "52.5"), planned(command(1, 100, excess = 2, excessLost = 3), listOf(cut)))
        assertEquals(mapOf(glue.materialId to "0.5"), planned(command(1, 0, excess = 1), listOf(cut, report(1, 100, excess = 4))))
        val lostExcess = report(1, 100, excess = 2).copy(excessLost = 2)
        assertEquals(mapOf(glue.materialId to "0.5"), planned(command(1, 0, excess = 1), listOf(cut, lostExcess)))
        assertEquals(mapOf(varnish.materialId to "20.6"), planned(command(2, 100, excess = 3)))
        val all = order.inWork().automaticUse(listOf(cut, report(1, 100, excess = 4)))
        val totals = listOf(plate, paint, glue).map { all.getValue(it.materialId).stripTrailingZeros().toPlainString() }
        assertEquals(listOf("11", "10.5", "52"), totals)
    }

    @Test fun plannedCardCountsLotAndExcess() {
        val bend = RoutingProgress.of(order.inWork(), listOf(cut)).pieces.single().steps[1]
        assertEquals(PlannedMaterials.named(order, MaterialUse.planned(order.inWork(), listOf(cut), command(1, 105))), bend.planned)
        assertEquals(listOf(q("52.5")), bend.planned.map { it.quantity })
        val onlyExcess = RoutingProgress.of(order.inWork(), listOf(cut, report(1, 100))).pieces.single().steps[1]
        assertEquals(listOf(q("2.5")), onlyExcess.planned.map { it.quantity })
        assertEquals(emptyList<Any>(), RoutingProgress.of(order.inWork(), bentWithExcess).pieces.single().steps[1].planned)
    }

    /** O destino do excedente chega pela chave; sem chave, nenhum; chave desconhecida, recusada. */
    @Test fun theExcessDestinationTravelsByItsKey() {
        assertEquals(listOf(NEXT, STOCK, null), listOf("next", "stock", null).map { RoutingProgress.excessDestination(it) })
        val refused = assertThrows<DomainError.Invalid> { RoutingProgress.excessDestination("lixo") }
        assertEquals("Destino do excedente inválido", refused.message)
    }
}
