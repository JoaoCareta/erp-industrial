package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import java.math.BigDecimal
import java.util.UUID

/**
 * Um material numa etapa: o previsto e o real somados dos apontamentos dela e [amount], a diferença valorada
 * `(real − previsto) × custo gravado` de cada apontamento; positiva é excesso, negativa é economia. A linha do encerramento
 * não tem peça nem etapa ([Economy.CLOSURE]). Sem custo gravado em algum apontamento, [uncosted]; sem nenhum, [amount] nulo.
 */
data class StepUsage(
    val pieceIndex: Int?,
    val stepIndex: Int?,
    val stage: String,
    val planned: Quantity,
    val actual: Quantity,
    val amount: Money?,
    val uncosted: Boolean,
)

/** Um material da OS com as etapas em que foi apontado; [amount] e [uncosted] como em [StepUsage], somados das etapas. */
data class MaterialUsage(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val planned: Quantity,
    val actual: Quantity,
    val amount: Money?,
    val uncosted: Boolean,
    val steps: List<StepUsage>,
)

/** Economia, excesso e economia líquida (economia − excesso) da OS; nulos para quem não vê os custos das OS. */
data class ConsumptionSummary(val saving: Money?, val excess: Money?, val net: Money?, val materials: List<MaterialUsage>)

/**
 * Economia e excesso da OS (Economia). A diferença é classificada por material e etapa: a etapa cuja diferença valorada é
 * negativa soma em Economia; positiva, em Excesso. Apontamento estornado não conta. A perda do encerramento é uma linha com
 * previsto zero, sempre excesso. Material sem custo mostra só quantidades e fica fora dos totais. A soma é exata e só o
 * total de cada linha e de cada indicador vira dinheiro.
 */
object Economy {
    const val CLOSURE = "Encerramento"

    /** Os apontamentos de um material em [at], a peça e a etapa; nulo no encerramento. */
    private class Line(val at: Pair<Int, Int>?, rows: List<ReportMaterial>) {
        val planned = rows.fold(Quantity.ZERO) { sum, row -> sum + row.planned }
        val actual = rows.fold(Quantity.ZERO) { sum, row -> sum + row.actual }
        val uncosted = rows.any { it.unitCost == null }
        val difference: BigDecimal? = rows.mapNotNull { row -> row.unitCost?.let { (row.actual - row.planned).value * it.amount } }
            .takeIf { it.isNotEmpty() }?.fold(BigDecimal.ZERO, BigDecimal::add)

        fun usage(order: ProductionOrder, showCosts: Boolean) = StepUsage(
            at?.first,
            at?.second,
            at?.let { (piece, step) -> order.route(piece)?.getOrNull(step)?.name.orEmpty() } ?: CLOSURE,
            planned,
            actual,
            difference?.takeIf { showCosts }?.let(Money::of),
            uncosted,
        )
    }

    fun of(
        order: ProductionOrder,
        reports: List<StageReport>,
        rows: Map<UUID, List<ReportMaterial>>,
        closure: List<ReportMaterial>,
        showCosts: Boolean,
    ): ConsumptionSummary {
        val used = reports.filterNot { it.reversed }.flatMap { report ->
            rows[report.requestId].orEmpty().map { (report.pieceIndex to report.stepIndex) to it }
        } + closure.map { null to it }
        val byMaterial = used.groupBy { it.second.materialId }
        val lines = order.materials.mapNotNull { material ->
            byMaterial[material.materialId]?.let { found ->
                material to found.groupBy({ it.first }, { it.second }).map { (at, list) -> Line(at, list) }
                    .sortedWith(compareBy<Line, Int?>(nullsLast()) { it.at?.first }.thenBy { it.at?.second })
            }
        }
        val materials = lines.map { (material, steps) ->
            val differences = steps.mapNotNull { it.difference }
            MaterialUsage(
                material.materialId,
                material.name,
                material.unitCode,
                steps.fold(Quantity.ZERO) { sum, line -> sum + line.planned },
                steps.fold(Quantity.ZERO) { sum, line -> sum + line.actual },
                differences.takeIf { showCosts && it.isNotEmpty() }?.let { Money.of(it.fold(BigDecimal.ZERO, BigDecimal::add)) },
                steps.any { it.uncosted },
                steps.map { it.usage(order, showCosts) },
            )
        }
        if (!showCosts) return ConsumptionSummary(null, null, null, materials)
        val differences = lines.flatMap { it.second }.mapNotNull { it.difference }
        val saving = differences.fold(BigDecimal.ZERO) { sum, difference -> sum - difference.min(BigDecimal.ZERO) }
        val excess = differences.fold(BigDecimal.ZERO) { sum, difference -> sum + difference.max(BigDecimal.ZERO) }
        return ConsumptionSummary(Money.of(saving), Money.of(excess), Money.of(saving - excess), materials)
    }
}
