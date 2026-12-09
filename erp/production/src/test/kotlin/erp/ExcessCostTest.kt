package erp

import erp.production.api.ExcessDestination
import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.domain.ExcessCost
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.StageCommand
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
    private val panel = OrderPiece("Painel", 1, listOf(step("Corte", "2"), step("Dobra", "1"), step("Pintura", "0")))
    private val order = ProductionOrder(
        UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel", 1, 100, now, now, listOf(panel), listOf(paint, glue),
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

    private fun cost(reports: Map<StageReport, List<ReportMaterial>>, step: Int, rates: Map<String, Money> = this.rates) =
        ExcessCost.unitCost(order, reports.keys.toList(), reports.mapKeys { it.key.requestId }, 0, step, rates)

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
        val entering = ExcessCost.entering(order, listOf(lot), used, listOf(line(paint, "10", "1.00")), UUID.randomUUID(), command, rates)
        assertEquals(unit("4"), entering)
    }

    /** O excedente entra na etapa em que foi apontado; na última etapa da peça, pronto. */
    @Test fun theExcessEntersAtItsStepOrReadyAtTheLast() {
        assertEquals(listOf("Corte", "Dobra", null), (0..2).map { ExcessCost.stage(order, 0, it) })
        val stocked = listOf(report(0, 100, excess = 5), extra.copy(excessTo = ExcessDestination.STOCK), report(2, 100, excess = 3))
        assertEquals(listOf(null, 5, 3), stocked.map { ExcessCost.stocked(order, it) })
        assertNull(ExcessCost.stocked(order, report(2, 100)))
    }
}
