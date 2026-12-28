package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.kernel.minutes
import erp.stock.api.StockPart
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/**
 * Um material numa etapa: o previsto e o real somados dos apontamentos dela e [amount], a diferença de quantidade
 * `real − previsto` valorada pelo custo médio gravado da linha ([Economy]); positiva é excesso, negativa é economia. A linha
 * do encerramento não tem peça nem etapa ([Economy.CLOSURE]). Sem custo gravado em algum apontamento, [uncosted]; sem nenhum,
 * [amount] nulo.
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

/** As peças do estoque que a OS recebeu: a [quantity] e o valor pelo custo da reserva, nulo sem custo ou sem `orders.data.costs`. */
data class StockPartsUsage(val quantity: Int, val amount: Money?) {
    companion object {
        /** Nulo sem peças do estoque; o valor soma `quantidade × custo` das peças com custo e arredonda uma vez só. */
        fun of(parts: List<StockPart>, showCosts: Boolean): StockPartsUsage? = parts.takeIf { it.isNotEmpty() }?.let { received ->
            val costed = received.mapNotNull { part -> part.unitCost?.let { it.amount * part.quantity.toBigDecimal() } }
            val amount = costed.takeIf { showCosts && it.isNotEmpty() }?.let { Money.of(it.fold(BigDecimal.ZERO, BigDecimal::add)) }
            StockPartsUsage(received.sumOf { it.quantity }, amount)
        }
    }
}

/**
 * Economia, excesso e economia líquida (economia − excesso) da OS; nulos para quem não vê os custos das OS. [stockParts], as
 * peças do estoque que a OS recebeu ("Peças do estoque"), nulo sem elas.
 */
data class ConsumptionSummary(
    val saving: Money?,
    val excess: Money?,
    val net: Money?,
    val materials: List<MaterialUsage>,
    val stockParts: StockPartsUsage? = null,
)

/**
 * Economia e excesso da OS (Economia). A diferença é classificada por material e etapa pelo sinal da diferença de
 * quantidade `real − previsto` da linha: negativa soma em Economia; positiva, em Excesso; zero, em nenhum. O R$ da linha é
 * essa diferença × o custo médio gravado da linha, a média dos custos de cada apontamento ponderada pelo real dele (pelo
 * previsto, quando o real é zero). Os apontamentos sem custo gravado ficam fora da diferença em R$ e da média. Apontamento
 * estornado não conta. A perda do encerramento é uma linha com previsto zero, sempre excesso. Material sem custo mostra só
 * quantidades e fica fora dos totais. A conta é exata e só o total de cada linha e de cada indicador vira dinheiro.
 */
object Economy {
    const val CLOSURE = "Encerramento"

    /** O peso do custo do apontamento na média da linha: o real, ou o previsto quando o real é zero. */
    private val ReportMaterial.weight get() = actual.takeUnless { it.isZero } ?: planned

    /** Os apontamentos de um material em [at], a peça e a etapa; nulo no encerramento. */
    private class Line(val at: Pair<Int, Int>?, rows: List<ReportMaterial>) {
        val planned = rows.fold(Quantity.ZERO) { sum, row -> sum + row.planned }
        val actual = rows.fold(Quantity.ZERO) { sum, row -> sum + row.actual }
        val uncosted = rows.any { it.unitCost == null }
        val difference: BigDecimal? = rows.mapNotNull { row -> row.unitCost?.takeIf { row.weight > Quantity.ZERO }?.let { row to it } }
            .takeIf { it.isNotEmpty() }?.let { costed ->
                val quantity = costed.fold(BigDecimal.ZERO) { sum, (row) -> sum + (row.actual - row.planned).value }
                val weight = costed.fold(BigDecimal.ZERO) { sum, (row) -> sum + row.weight.value }
                val cost = costed.fold(BigDecimal.ZERO) { sum, (row, unit) -> sum + row.weight.value * unit.amount }
                quantity * cost.divide(weight, MathContext.DECIMAL128)
            }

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
        val stock = StockPartsUsage.of(order.stockParts, showCosts)
        if (!showCosts) return ConsumptionSummary(null, null, null, materials, stock)
        val differences = lines.flatMap { it.second }.mapNotNull { it.difference }
        val saving = differences.fold(BigDecimal.ZERO) { sum, difference -> sum - difference.min(BigDecimal.ZERO) }
        val excess = differences.fold(BigDecimal.ZERO) { sum, difference -> sum + difference.max(BigDecimal.ZERO) }
        return ConsumptionSummary(Money.of(saving), Money.of(excess), Money.of(saving - excess), materials, stock)
    }
}

private val MINUTES_PER_HOUR = 60.toBigDecimal()

/**
 * O custo calculado do intermediário sem a perda do encerramento, o custo médio de cada material da OS (dia na fábrica, A2-24)
 * e o [service] dos terceiros que já está no [total] (R1-07).
 */
data class ClosureEstimate(val total: Money, val unitCosts: Map<UUID, UnitCost>, val service: Money)

/**
 * O custo apurado do intermediário ao encerrar (dia na fábrica, A2-23 e A2-24): o material baixado nos apontamentos vivos pelo
 * custo médio gravado em cada linha, a perda do encerramento ([losses], já com o custo médio do momento) e, por apontamento,
 * o que a etapa trabalhou (boas, perdidas e excedente) × os minutos por unidade dela × o R$/hora ([rates]). A linha sem custo e
 * a etapa sem R$/hora ficam fora, como na [Economy]. Na linha de peça, os minutos da etapa são do kit e se dividem pelas peças
 * por kit, como no [ExcessCost] sem a ficha da peça. O serviço reconhecido das etapas que terceiros fizeram na OS ([service])
 * entra inteiro, já em centavos (R1-07, decisão de 11/12); a OS precisa vir com as etapas deles ([ProductionOrder.withPartners]).
 * A perda soma-se como a tela a mostra antes de confirmar: cada linha aos centavos, sobre o custo sem perda já aos centavos (dia
 * na fábrica, R2-04).
 */
object ClosureCost {
    fun of(
        order: ProductionOrder,
        reports: List<StageReport>,
        rows: Map<UUID, List<ReportMaterial>>,
        losses: List<ReportMaterial>,
        rates: Map<String, Money>,
    ): Money {
        val live = reports.filterNot { it.reversed }
        val materials = live.flatMap { rows[it.requestId].orEmpty() }.sumOf { it.value() }
        val labor = live.sumOf { report ->
            val step = order.route(report.pieceIndex)?.getOrNull(report.stepIndex)
            val rate = step?.let { rates[it.name] } ?: return@sumOf BigDecimal.ZERO
            val perKit = order.pieces.getOrNull(report.pieceIndex)?.perKit ?: 1
            val worked = (report.quantity + report.lost + report.excess + report.excessLost).toBigDecimal()
            (worked * step.minutes() * rate.amount).divide(MINUTES_PER_HOUR * perKit.toBigDecimal(), MathContext.DECIMAL128)
        }
        return losses.fold(Money.of(materials + labor) + service(order)) { total, line -> total + Money.of(line.value()) }
    }

    /** O serviço reconhecido dos lotes de terceiro da OS, preço unitário × devolvidas, como o lote o mostra (R1-07). */
    fun service(order: ProductionOrder): Money = order.partnerSteps.fold(Money.ZERO) { total, step -> total + step.service }

    /** Quantidade × custo médio gravado; a linha sem custo fica fora. */
    private fun ReportMaterial.value(): BigDecimal = unitCost?.let { actual.value * it.amount } ?: BigDecimal.ZERO
}
