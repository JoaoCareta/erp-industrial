package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.UnitCost
import erp.shared.kernel.minutes
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

private val MINUTES_PER_HOUR = 60.toBigDecimal()

/**
 * Custo unitário com que o excedente entra no estoque de peças (Decisão 5 do plano do estoque de peças): por etapa até a de
 * entrada, o R$ de material dos apontamentos vivos dela ÷ as peças concluídas nela (lote + excedente), mais os minutos por peça
 * pelo R$/hora da etapa. A linha de material sem custo médio fica fora (como na [Economy]); a etapa sem R$/hora conta só o
 * material; a etapa sem peça concluída não soma. Nada valorado: nulo ("sem custo").
 */
object ExcessCost {
    fun unitCost(
        order: ProductionOrder,
        reports: List<StageReport>,
        materials: Map<UUID, List<ReportMaterial>>,
        pieceIndex: Int,
        stepIndex: Int,
        rates: Map<String, Money>,
    ): UnitCost? {
        val piece = order.pieces[pieceIndex]
        val live = reports.filter { !it.reversed && it.pieceIndex == pieceIndex }
        val parts = piece.steps.take(stepIndex + 1).flatMapIndexed { index, step ->
            val work = live.filter { it.stepIndex == index }
            val concluded = work.sumOf { it.quantity.toLong() + it.excess }.toBigDecimal()
            if (concluded.signum() == 0) return@flatMapIndexed emptyList()
            val material = work.flatMap { materials[it.requestId].orEmpty() }
                .mapNotNull { line -> line.unitCost?.let { line.actual.value * it.amount } }
                .takeIf { it.isNotEmpty() }?.let { per(sum(it), concluded) }
            val minutes = step.minutes()
            val labor = rates[step.name]?.takeIf { minutes.signum() > 0 }
                ?.let { per(minutes * it.amount, MINUTES_PER_HOUR * piece.perKit.toBigDecimal()) }
            listOfNotNull(material, labor)
        }
        return parts.takeIf { it.isNotEmpty() }?.let { UnitCost.of(sum(it)) }
    }

    /**
     * O custo do excedente do [command] que entra agora no estoque, com a chave [request] e os [materials] dele, sobre os
     * apontamentos gravados [before] e os materiais deles ([used]).
     */
    fun entering(
        order: ProductionOrder,
        before: List<StageReport>,
        used: Map<UUID, List<ReportMaterial>>,
        materials: List<ReportMaterial>,
        request: UUID,
        command: StageCommand,
        rates: Map<String, Money>,
    ): UnitCost? {
        val reported = with(command) {
            StageReport(request, pieceIndex, stepIndex, quantity, emptyList(), null, Instant.EPOCH, lost, excess = excess)
        }
        return unitCost(order, before + reported, used + (request to materials), command.pieceIndex, command.stepIndex, rates)
    }

    /** A etapa do estoque em que entra o excedente da etapa [stepIndex] da peça [pieceIndex]: a dela, ou nula (pronta) na última. */
    fun stage(order: ProductionOrder, pieceIndex: Int, stepIndex: Int): String? =
        order.pieces[pieceIndex].steps.takeIf { stepIndex < it.lastIndex }?.get(stepIndex)?.name

    /** As peças de excedente que o apontamento [report] pôs no estoque de peças; nulo se não pôs. */
    fun stocked(order: ProductionOrder, report: StageReport): Int? = with(report) {
        excess.takeIf { ExcessRules.toStock(order, StageCommand(pieceIndex, stepIndex, quantity, excess = excess, excessTo = excessTo)) }
    }

    private fun sum(values: List<BigDecimal>) = values.fold(BigDecimal.ZERO, BigDecimal::add)

    private fun per(value: BigDecimal, count: BigDecimal) = value.divide(count, Limits.UNIT_COST_SCALE, RoundingMode.HALF_UP)
}
