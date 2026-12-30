package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.domain.ConsumptionSummary
import erp.production.domain.Economy
import erp.production.domain.MaterialUsage
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.StageReport
import erp.production.domain.StepUsage
import erp.production.domain.StockPartsUsage
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.UnitCost
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/**
 * Economia, excesso e economia líquida da OS: a Casa passa pelo Corte (chapa) e pela Pintura (tinta); o roteiro do produto
 * termina na Embalagem, onde o item direto (a cola) é baixado.
 */
@Tag("unit")
class EconomyTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val sheet = material("Chapa", "un")
    private val paint = material("Tinta", "L")
    private val glue = material("Cola", "G")
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "K", "Kit", 1, 10, now, now,
        listOf(OrderPiece("Casa", 1, listOf(RouteStep("Corte"), RouteStep("Pintura")))),
        listOf(sheet, paint, glue),
        productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")),
    )
    private val rows = mutableMapOf<UUID, List<ReportMaterial>>()
    private val reports = mutableListOf<StageReport>()

    private fun material(name: String, unit: String) = OrderMaterial(UUID.randomUUID(), name, UUID.randomUUID(), unit, q("1"), q("10"))

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun money(text: String) = Money.of(text.toBigDecimal())

    private fun row(material: OrderMaterial, planned: String, actual: String, cost: String?) =
        ReportMaterial(material.materialId, q(planned), q(actual), cost?.let { UnitCost.of(it.toBigDecimal()) })

    private fun report(piece: Int, step: Int, vararg used: ReportMaterial, reversed: Boolean = false) {
        val id = UUID.randomUUID()
        reports += StageReport(id, piece, step, 1, emptyList(), "Ana", now, reversed = reversed)
        rows[id] = used.toList()
    }

    private fun summary(closure: List<ReportMaterial> = emptyList(), showCosts: Boolean = true) =
        Economy.of(order, reports, rows, closure, showCosts)

    private fun ConsumptionSummary.totals() = listOf(saving, excess, net)

    private fun ConsumptionSummary.of(material: OrderMaterial) = materials.single { it.materialId == material.materialId }

    /** Tinta: 0,4 previsto, 0,3 real a R$ 10/L = economia de 1,00; chapa: 2 previsto, 2,5 real a R$ 8 = excesso de 4,00. */
    @Test fun differenceIsClassifiedPerMaterialAndStage() {
        report(0, 1, row(paint, "0.4", "0.3", "10"))
        report(0, 0, row(sheet, "2", "2.5", "8"))
        report(0, 0, row(glue, "1", "1.1", "5"))
        report(0, 0, row(glue, "1", "0.9", "5"))
        val result = summary()
        assertEquals(listOf(money("1"), money("4"), money("-3")), result.totals())
        assertEquals(listOf(sheet, paint, glue).map { it.materialId }, result.materials.map { it.materialId })
        assertEquals(
            MaterialUsage(
                paint.materialId,
                "Tinta",
                "L",
                q("0.4"),
                q("0.3"),
                money("-1"),
                false,
                listOf(StepUsage(0, 1, "Pintura", q("0.4"), q("0.3"), money("-1"), false)),
            ),
            result.of(paint),
        )
        assertEquals(listOf(StepUsage(0, 0, "Corte", q("2"), q("2"), money("0"), false)), result.of(glue).steps)
    }

    /**
     * A mesma etapa apontada a R$ 10 e depois a R$ 12: a linha vale pelos custos gravados, na média ponderada pelo real
     * (0,5 e 0,5 → R$ 11), e 0,2 a mais dá R$ 2,20.
     */
    @Test fun eachRowUsesItsOwnSnapshotCost() {
        report(0, 1, row(paint, "0.4", "0.5", "10"))
        report(0, 1, row(paint, "0.4", "0.5", "12"))
        val result = summary()
        assertEquals(listOf(money("0"), money("2.2"), money("-2.2")), result.totals())
        assertEquals(money("2.2"), result.of(paint).steps.single().amount)
    }

    /** O lado é o sinal da diferença de quantidade: +0,1 a R$ 10 e −0,1 a R$ 12 na mesma etapa não são economia nem excesso. */
    @Test fun theQuantityDifferenceDecidesTheSide() {
        report(0, 1, row(paint, "0.4", "0.5", "10"))
        report(0, 1, row(paint, "0.4", "0.3", "12"))
        assertEquals(listOf(money("0"), money("0"), money("0")), summary().totals())
        assertEquals(money("0"), summary().of(paint).steps.single().amount)
    }

    /**
     * +0,2 a R$ 10 (real 0,6) e −0,1 a R$ 25 (real 0,3): a quantidade diz excesso de 0,1, valorado pela média ponderada pelo
     * real, (0,6 × 10 + 0,3 × 25) ÷ 0,9 = R$ 15 → excesso de R$ 1,50, mesmo com o R$ de cada apontamento somando economia.
     * O apontamento com real zero pesa pelo previsto.
     */
    @Test fun theLineCostIsTheAverageWeightedByTheActual() {
        report(0, 0, row(sheet, "0.4", "0.6", "10"))
        report(0, 0, row(sheet, "0.4", "0.3", "25"))
        assertEquals(listOf(money("0"), money("1.5"), money("-1.5")), summary().totals())
        report(0, 1, row(paint, "1", "0", "20"))
        report(0, 1, row(paint, "1", "1", "10"))
        assertEquals(money("-15"), summary().of(paint).amount)
        // Sem real nem previsto, o apontamento não pesa na média nem soma diferença.
        report(0, 1, row(glue, "0", "0", "5"))
        assertNull(summary().of(glue).amount)
    }

    @Test fun reversedReportsDoNotCount() {
        report(0, 0, row(sheet, "2", "3", "8"), reversed = true)
        report(0, 1, row(paint, "0.4", "0.5", "10"))
        val result = summary()
        assertEquals(listOf(paint.materialId), result.materials.map { it.materialId })
        assertEquals(listOf(money("0"), money("1"), money("-1")), result.totals())
    }

    /** A perda do encerramento é uma linha sem peça nem etapa, com previsto zero: sempre excesso. */
    @Test fun closureLossAddsToExcess() {
        report(0, 0, row(sheet, "2", "2", "8"))
        val result = summary(listOf(row(sheet, "0", "1", "8")))
        assertEquals(listOf(money("0"), money("8"), money("-8")), result.totals())
        val usage = result.of(sheet)
        assertEquals(listOf(q("2"), q("3"), money("8")), listOf(usage.planned, usage.actual, usage.amount))
        assertEquals(StepUsage(null, null, "Encerramento", q("0"), q("1"), money("8"), false), usage.steps.last())
        assertEquals(listOf("Corte", "Encerramento"), usage.steps.map { it.stage })
    }

    /** O item direto do produto é baixado na última etapa do roteiro do produto e leva o nome dela. */
    @Test fun productStepsAreNamedByTheProductRoute() {
        report(1, 1, row(glue, "3", "2", "1"))
        report(0, 1, row(glue, "1", "1", "1"))
        report(0, 0, row(glue, "1", "1", "1"))
        val steps = summary().of(glue).steps
        assertEquals(listOf("Corte", "Pintura", "Embalagem"), steps.map { it.stage })
        assertEquals(listOf(0 to 0, 0 to 1, 1 to 1), steps.map { it.pieceIndex to it.stepIndex })
    }

    /** Material sem custo mostra só quantidades e fica fora dos totais; com tudo sem custo, os totais são zero. */
    @Test fun uncostedMaterialShowsQuantitiesOnly() {
        report(0, 1, row(paint, "0.4", "0.6", null))
        val alone = summary()
        assertEquals(listOf(money("0"), money("0"), money("0")), alone.totals())
        assertEquals(StepUsage(0, 1, "Pintura", q("0.4"), q("0.6"), null, true), alone.of(paint).steps.single())
        assertEquals(listOf(null, true), alone.of(paint).let { listOf(it.amount, it.uncosted) })
        report(0, 0, row(sheet, "2", "2.5", "8"))
        report(0, 1, row(paint, "0.4", "0.4", "10"))
        val mixed = summary()
        assertEquals(listOf(money("0"), money("4"), money("-4")), mixed.totals())
        assertEquals(StepUsage(0, 1, "Pintura", q("0.8"), q("1"), money("0"), true), mixed.of(paint).steps.single())
        assertEquals(false, mixed.of(sheet).uncosted)
    }

    @Test fun withoutCostsPermissionThereIsNoMoney() {
        report(0, 0, row(sheet, "2", "2.5", "8"))
        val result = summary(listOf(row(sheet, "0", "1", "8")), showCosts = false)
        assertEquals(listOf(null, null, null), result.totals())
        val usage = result.of(sheet)
        assertNull(usage.amount)
        assertEquals(listOf(null, null), usage.steps.map { it.amount })
        assertEquals(listOf(q("2"), q("3.5")), listOf(usage.planned, usage.actual))
    }

    /** Três apontamentos de 1 a R$ 0,333333 somam 0,999999: só a linha e o indicador arredondam, a R$ 1,00. */
    @Test fun onlyLineAndIndicatorTotalsAreRounded() {
        repeat(3) { report(0, 1, row(paint, "0", "1", "0.333333")) }
        val result = summary()
        assertEquals(money("1"), result.of(paint).steps.single().amount)
        assertEquals(money("1"), result.of(paint).amount)
        assertEquals(listOf(money("0"), money("1"), money("-1")), result.totals())
    }

    /** As peças do estoque aparecem na Economia pela quantidade; o valor, pelo custo da reserva, só para quem vê os custos. */
    @Test fun stockPartsShowWithCostOnlyForCosts() {
        assertNull(summary().stockParts)
        val parts =
            listOf(
                StockPart(UUID.randomUUID(), 0, 1, 3, UnitCost.of("1.333333".toBigDecimal())),
                StockPart(UUID.randomUUID(), 0, 1, 2, null),
            )
        val received = order.copy(stockParts = parts)
        assertEquals(StockPartsUsage(5, money("4")), Economy.of(received, reports, rows, emptyList(), true).stockParts)
        assertEquals(StockPartsUsage(5, null), Economy.of(received, reports, rows, emptyList(), false).stockParts)
        val uncosted = order.copy(stockParts = parts.drop(1))
        assertEquals(StockPartsUsage(2, null), Economy.of(uncosted, reports, rows, emptyList(), true).stockParts)
    }
}
