package erp.production.domain

import erp.production.api.StageReport
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.UnitCost
import erp.shared.kernel.minutes
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

private val MINUTES_PER_HOUR = 60.toBigDecimal()

/**
 * A mão de obra do excedente: o R$/hora de cada etapa e os minutos por peça da ficha congelada da peça, os mesmos que o custo
 * da Engenharia soma (o tempo padrão e o corte inclusos). Sem a ficha da peça (formato antigo), nulo: os minutos da linha
 * são do kit e se dividem pelas peças por kit.
 */
data class ExcessLabor(val rates: Map<String, Money>, val minutesPerPiece: Map<String, BigDecimal>? = null)

/**
 * Custo unitário com que o excedente entra no estoque de peças (Decisão 5 do plano do estoque de peças): por etapa até a de
 * entrada, o R$ dos materiais da peça nos apontamentos vivos dela (o insumo marcado na etapa e o material da etapa, nunca o
 * item direto do kit, mesmo quando é o mesmo material: [MaterialUse.ofPiece]) ÷ as peças concluídas nela (lote + excedente),
 * mais os minutos por peça ([ExcessLabor]) pelo R$/hora. A linha de material sem custo médio fica fora (como na [Economy]); a
 * etapa sem R$/hora conta só o material; a etapa sem peça concluída não soma. Nada valorado: nulo ("sem custo").
 */
object ExcessCost {
    /** O custo com os [reports] da OS, do mais novo para o mais antigo, e os [materials] de cada um. */
    fun unitCost(
        order: ProductionOrder,
        reports: List<StageReport>,
        materials: Map<UUID, List<ReportMaterial>>,
        pieceIndex: Int,
        stepIndex: Int,
        labor: ExcessLabor,
    ): UnitCost? {
        val rates = labor.rates
        val piece = order.pieces[pieceIndex]
        val live = reports.filter { !it.reversed && it.pieceIndex == pieceIndex }
        val parts = piece.steps.take(stepIndex + 1).flatMapIndexed { index, step ->
            val work = live.filter { it.stepIndex == index }
            val concluded = work.sumOf { it.quantity.toLong() + it.excess }.toBigDecimal()
            if (concluded.signum() == 0) return@flatMapIndexed emptyList()
            val material = work.flatMapIndexed { at, report ->
                MaterialUse.ofPiece(order, report, work.drop(at + 1), materials[report.requestId].orEmpty())
            }.mapNotNull { (line, used) -> line.unitCost?.let { used * it.amount } }
                .takeIf { it.isNotEmpty() }?.let { per(sum(it), concluded) }
            val minutes = labor.minutesPerPiece?.let { it[step.name] ?: BigDecimal.ZERO }
                ?: step.minutes().divide(piece.perKit.toBigDecimal(), MathContext.DECIMAL128)
            val time = rates[step.name]?.takeIf { minutes.signum() > 0 }?.let { per(minutes * it.amount, MINUTES_PER_HOUR) }
            listOfNotNull(material, time)
        }
        return parts.takeIf { it.isNotEmpty() }?.let { UnitCost.of(sum(it)) }
    }

    /**
     * O custo do excedente do [command] que entra agora no estoque, com a chave [request] e os [materials] dele, sobre os
     * apontamentos gravados [before], do mais novo para o mais antigo, e os materiais deles ([used]).
     */
    fun entering(
        order: ProductionOrder,
        before: List<StageReport>,
        used: Map<UUID, List<ReportMaterial>>,
        materials: List<ReportMaterial>,
        request: UUID,
        command: StageCommand,
        labor: ExcessLabor,
    ): UnitCost? {
        val reported = with(command) {
            StageReport(
                request, pieceIndex, stepIndex, quantity, emptyList(), null, Instant.EPOCH, lost,
                excess = excess, excessLost = excessLost,
            )
        }
        return unitCost(order, listOf(reported) + before, used + (request to materials), command.pieceIndex, command.stepIndex, labor)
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
