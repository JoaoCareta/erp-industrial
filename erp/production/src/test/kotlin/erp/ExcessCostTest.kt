package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.domain.ExcessCost
import erp.production.domain.ExcessDestination
import erp.production.domain.ExcessLabor
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.shared.kernel.Money
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.UnitCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * Custo da entrada do excedente (Decisão 5 do plano do estoque de peças): por etapa até a de entrada, o material baixado mais os
 * minutos pela taxa da etapa, divididos pelas peças concluídas nela (lote e excedente). A OS de 100 Painéis corta (2 min),
 * dobra (1 min) e pinta (sem tempo); a tinta sai no Corte.
 */
@Tag("unit")
class ExcessCostTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("2"), q("200"))
    private val glue = OrderMaterial(UUID.randomUUID(), "Cola", UUID.randomUUID(), "G", q("1"), q("100"))
    private val box = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "UN", q("1"), q("100"))
    private val varnish = OrderMaterial(UUID.randomUUID(), "Verniz", UUID.randomUUID(), "L", q("0.5"), q("50"))
    private val panel = OrderPiece(
        "Painel",
        1,
        listOf(step("Corte", "2"), step("Dobra", "1"), step("Pintura", "0")),
        inputs = listOf(PieceInput(paint.materialId, "Corte", q("2")), PieceInput(glue.materialId, "Dobra", q("1"))),
    )
    private val order = ProductionOrder(
        UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel", 1, 100, now, now, listOf(panel), listOf(paint, glue, box, varnish),
    )
    private val rates = mapOf("Corte" to money("60"), "Dobra" to money("30"))

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun money(text: String) = Money.of(text.toBigDecimal())

    private fun unit(text: String) = UnitCost.of(text.toBigDecimal())

    private fun step(name: String, minutes: String) =
        RouteStep(name, parameters = listOf(StepParameter(ParameterKind.TIME, name, minutes = minutes.toBigDecimal())))

    private fun report(step: Int, done: Int, excess: Int = 0, reversed: Boolean = false, lost: Int = 0) = StageReport(
        UUID.randomUUID(), 0, step, done, emptyList(), "Ana", now, lost, reversed,
        excess = excess, excessTo = ExcessDestination.NEXT.takeIf { excess > 0 },
    )

    private fun line(material: OrderMaterial, actual: String, cost: String?) =
        ReportMaterial(material.materialId, q(actual), q(actual), cost?.let(::unit))

    private fun cost(
        reports: Map<StageReport, List<ReportMaterial>>,
        step: Int,
        rates: Map<String, Money> = this.rates,
        on: ProductionOrder = order,
        minutes: Map<String, BigDecimal>? = null,
    ) = ExcessCost.unitCost(on, reports.keys.toList(), reports.mapKeys { it.key.requestId }, 0, step, ExcessLabor(rates, minutes))

    private val lot = report(0, 100)
    private val extra = report(0, 0, excess = 5)

    /** Corte: R$ 210,00 de tinta ÷ 105 + 2 min a R$ 60,00/h = 4,00; Dobra: 1 min a R$ 30,00/h = 0,50; em Dobra, 4,50. */
    @Test fun sumsMaterialAndTimePerStepOverEveryConcludedPiece() {
        val reports = mapOf(
            lot to listOf(line(paint, "200", "1.00")),
            extra to listOf(line(paint, "10", "1.00")),
            report(1, 100) to emptyList(),
            report(1, 50, reversed = true) to listOf(line(glue, "500", "9.00")),
            report(0, 100, reversed = true) to listOf(line(paint, "500", "9.00")),
        )
        assertEquals(unit("4"), cost(reports, 0))
        assertEquals(unit("4.5"), cost(reports, 1))
        // A Pintura sem tempo nem material soma nada.
        assertEquals(unit("4.5"), cost(reports + (report(2, 100) to emptyList()), 2))
    }

    /** A etapa sem R$/hora conta só o material; a peça perdida não divide o custo. */
    @Test fun stepWithoutRateCountsOnlyMaterial() {
        val reports = mapOf(
            lot to listOf(line(paint, "200", "1.00")),
            extra to listOf(line(paint, "10", "1.00")),
            report(1, 100, lost = 5) to listOf(line(glue, "100", "0.50")),
        )
        val noCut = mapOf("Dobra" to money("30"))
        assertEquals(unit("2.5"), cost(reports, 0, noCut + ("Corte" to money("15"))))
        assertEquals(unit("2.5"), cost(reports, 1, mapOf()))
        assertEquals(unit("3"), cost(reports, 1, noCut))
    }

    /** A linha sem custo médio fica fora, como na Economia; a etapa sem peça concluída também. */
    @Test fun uncostedLinesStayOut() {
        val reports = mapOf(
            lot to listOf(line(paint, "200", "1.05"), line(glue, "50", null)),
            report(0, 0, lost = 3) to listOf(line(paint, "6", "1.00")),
            report(1, 100) to listOf(line(glue, "100", null)),
        )
        assertEquals(unit("2.16"), cost(reports, 0, mapOf()))
        assertEquals(unit("2.16"), cost(reports, 1, mapOf()))
        val onlyLost = mapOf(report(0, 0, lost = 3) to listOf(line(paint, "6", "1.00")), report(1, 5) to emptyList())
        assertEquals(unit("0.5"), cost(onlyLost, 1))
    }

    /** Sem linha valorada nem R$/hora numa etapa com tempo, a entrada fica sem custo, nunca com zero. */
    @Test fun nothingValuedIsNull() {
        val reports = mapOf(lot to listOf(line(paint, "200", null)), extra to emptyList(), report(1, 100) to emptyList())
        assertNull(cost(reports, 1, mapOf()))
        assertNull(cost(reports, 1, mapOf("Pintura" to money("90"))))
        assertNull(cost(mapOf(report(2, 100) to emptyList()), 2, mapOf("Pintura" to money("90"))))
    }

    /** O apontamento que entra agora soma com os gravados: 100 cortados antes, mais 5 de excedente com 10 L. */
    @Test fun theEnteringReportCountsWithTheRecordedOnes() {
        val command = StageCommand(0, 0, 0, excess = 5, excessTo = ExcessDestination.STOCK)
        val used = mapOf(lot.requestId to listOf(line(paint, "200", "1.00")))
        val materials = listOf(line(paint, "10", "1.00"))
        val entering = ExcessCost.entering(order, listOf(lot), used, materials, UUID.randomUUID(), command, ExcessLabor(rates))
        assertEquals(unit("4"), entering)
    }

    /** O excedente entra na etapa em que foi apontado; na última etapa da peça, pronto. */
    @Test fun theExcessEntersAtItsStepOrReadyAtTheLast() {
        assertEquals(listOf("Corte", "Dobra", null), (0..2).map { ExcessCost.stage(order, 0, it) })
        val stocked = listOf(report(0, 100, excess = 5), extra.copy(excessTo = ExcessDestination.STOCK), report(2, 100, excess = 3))
        assertEquals(listOf(null, 5, 3), stocked.map { ExcessCost.stocked(order, it) })
        assertNull(ExcessCost.stocked(order, report(2, 100)))
    }

    /**
     * Na ficha da peça, os minutos por peça vêm da Engenharia (o tempo padrão e o corte inclusos), como no custo: com 4 peças por
     * kit, o Corte de 3 min por peça a R$ 60,00/h dá 3,00, sem dividir pelas peças do kit. Sem a ficha (formato antigo), os
     * minutos da linha são do kit e se dividem por ele: 2 min ÷ 4 = 0,50.
     */
    @Test fun minutesPerPieceComeFromThePartSheet() {
        val fours = order.copy(pieces = listOf(panel.copy(perKit = 4)))
        val reports = mapOf(report(0, 400) to emptyList<ReportMaterial>(), report(1, 400) to emptyList())
        val sheet = mapOf("Corte" to "3".toBigDecimal(), "Dobra" to "0.5".toBigDecimal())
        assertEquals(unit("3"), cost(reports, 0, on = fours, minutes = sheet))
        assertEquals(unit("3.25"), cost(reports, 1, on = fours, minutes = sheet))
        assertEquals(unit("0.5"), cost(reports, 0, on = fours))
    }

    /**
     * Só os materiais da peça na etapa contam: o insumo dela marcado ali e o material da etapa. O item direto (a caixa), que
     * sai com os kits terminados na última etapa, fica fora do custo da peça.
     */
    @Test fun theKitDirectItemStaysOutOfThePiece() {
        val varnished = panel.copy(steps = panel.steps.dropLast(1) + RouteStep("Pintura", parameters = listOf(uses(varnish))))
        val boxed = order.copy(pieces = listOf(varnished))
        val reports = mapOf(
            lot to listOf(line(paint, "200", "1.00"), line(glue, "100", "7.00")),
            report(1, 100) to emptyList(),
            report(2, 100, excess = 2) to listOf(line(varnish, "51", "2.00"), line(box, "100", "3.00")),
        )
        assertEquals(unit("4.5"), cost(reports, 1, on = boxed))
        assertEquals(unit("5.5"), cost(reports, 2, on = boxed))
    }

    /** O Quadro leva 2 kg de aço por peça e o kit, 8 kg do mesmo aço, direto: a OS de 2 tem uma etapa só, que termina os kits. */
    private val steel = OrderMaterial(UUID.randomUUID(), "Aço", UUID.randomUUID(), "KG", q("10"), q("20"))
    private val frame = OrderPiece("Quadro", 1, listOf(RouteStep("Corte")), inputs = listOf(PieceInput(steel.materialId, "Corte", q("2"))))
    private val framed = order.copy(quantity = 2, pieces = listOf(frame), materials = listOf(steel))

    /** O custo da entrada do [command], com o previsto da OS e o real que o operador informa ([typed]). */
    private fun entering(
        on: ProductionOrder,
        command: StageCommand,
        before: List<Pair<StageReport, List<ReportMaterial>>> = emptyList(),
        typed: String? = null,
    ): UnitCost? {
        val reports = before.map { it.first }
        val materials = ReportMaterials.of(on.inWork(), reports, command)
            .map { it.copy(actual = typed?.let(::q) ?: it.actual, unitCost = unit("1")) }
        val used = before.associate { (report, lines) -> report.requestId to lines }
        return ExcessCost.entering(on, reports, used, materials, UUID.randomUUID(), command, ExcessLabor(emptyMap()))
    }

    private fun steel(planned: String) = ReportMaterial(steel.materialId, q(planned), q(planned), unit("1"))

    /**
     * O mesmo aço na peça e no kit: 2 Quadros do lote e 1 de excedente levam 6 kg nas peças e 16 kg nos 2 kits. A R$ 1,00 o quilo,
     * o excedente entra a 2,00. Vale também com o lote apontado antes. O real diferente do previsto se reparte entre os dois usos:
     * metade dos 22 kg, metade do custo.
     */
    @Test fun aDirectItemOfTheSameMaterialNeverEntersTheExcessCost() {
        val together = StageCommand(0, 0, 2, excess = 1)
        assertEquals(q("22"), ReportMaterials.of(framed.inWork(), emptyList(), together).single().planned)
        assertEquals(unit("2"), entering(framed, together))
        assertEquals(unit("2"), entering(framed, StageCommand(0, 0, 0, excess = 1), listOf(report(0, 2) to listOf(steel("20")))))
        assertEquals(unit("1"), entering(framed, together, typed = "11"))
    }

    /**
     * Com rendimento, 1 unidade rende 4 peças e sai no ciclo inteiro: o lote de 2 a abriu, e o excedente que cabe nela não pede
     * outra. As 3 peças dividem 1 unidade, sem os 16 kg dos kits, também quando o segundo apontamento do lote só termina kits.
     */
    @Test fun aYieldedInputPaidByAnEarlierReportIsNotTheDirectItem() {
        val yielded = frame.copy(inputs = listOf(PieceInput(steel.materialId, "Corte", piecesPerPlate = 4, platesPerCut = 1)))
        val on = framed.copy(pieces = listOf(yielded), materials = listOf(steel.copy(required = q("17"))))
        val third = UnitCost.of("0.333333333333".toBigDecimal())
        assertEquals(third, entering(on, StageCommand(0, 0, 0, excess = 1), listOf(report(0, 2) to listOf(steel("17")))))
        val halves = listOf(report(0, 1) to listOf(steel("8")), report(0, 1) to listOf(steel("9")))
        assertEquals(third, entering(on, StageCommand(0, 0, 0, excess = 1), halves))
    }

    private fun uses(material: OrderMaterial) = StepParameter(
        ParameterKind.MATERIAL,
        material.name,
        materialId = material.materialId,
        unitId = material.unitId,
        quantity = "0.5".toBigDecimal(),
    )
}
