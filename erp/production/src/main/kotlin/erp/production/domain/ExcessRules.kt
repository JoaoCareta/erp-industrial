package erp.production.domain

import erp.production.api.ExcessDestination
import erp.production.api.StageReport
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict

/**
 * Excedente: peças cortadas além do lote, numa trilha paralela a ele (Decisão 1 do plano do estoque de peças). Nasce na primeira
 * etapa da peça, depois que o lote dela se esgota (as peças boas completam o lote antes, e a perda que sobra é do excedente),
 * até mais um lote na OS inteira, e segue no roteiro ([ExcessDestination.NEXT]) ou entra no estoque de peças
 * ([ExcessDestination.STOCK], sempre na última etapa). Nunca vira kit: o lote, os kits e o terminado não o contam.
 */
internal object ExcessRules {
    /**
     * O saldo do excedente de uma etapa com os apontamentos vivos [work] dela: [arriving] é o que a etapa anterior mandou
     * seguir; nulo na primeira etapa, onde o excedente nasce e não há disponível.
     */
    fun balance(lot: StepBalance, work: List<StageReport>, arriving: Long?): StepBalance {
        val done = work.sumOf { it.excess.toLong() }
        val lost = work.sumOf { it.excessLost.toLong() }
        return lot.copy(excessAvailable = arriving?.let { it - done - lost } ?: 0, excessDone = done, excessLost = lost)
    }

    /** O excedente que os apontamentos [work] de uma etapa mandaram seguir para a próxima. */
    fun following(work: List<StageReport>): Long = work.filter { it.excessTo == ExcessDestination.NEXT }.sumOf { it.excess.toLong() }

    /**
     * O apontamento manda excedente ao estoque de peças: escolheu o estoque ou está na última etapa da peça. O do produto intermediário
     * nunca: pronto, ele entra pela conferência no estoque do próprio produto intermediário.
     */
    fun toStock(order: ProductionOrder, command: StageCommand): Boolean = command.excess > 0 && !order.producesIntermediateProduct &&
        (command.excessTo == ExcessDestination.STOCK || command.stepIndex == order.pieces.getOrNull(command.pieceIndex)?.steps?.lastIndex)

    /** Valida o excedente do [command] contra o saldo [step] da etapa antes dele; o lote já foi validado. */
    fun requireValid(order: ProductionOrder, step: StepBalance, command: StageCommand) {
        val extra = command.excess.toLong() + command.excessLost
        if (extra == 0L) return
        val piece = order.pieces.getOrNull(command.pieceIndex) ?: conflict("O roteiro do produto não aceita excedente")
        ensureNoConflict(step.available == command.quantity.toLong() + command.lost) { "Aponte o lote da etapa antes do excedente" }
        // O kit precisa das peças boas: com excedente concluído, a perda do apontamento é do excedente, inclusive no corte.
        ensureNoConflict(command.excess == 0 || command.lost == 0) { "As peças boas completam o lote antes do excedente" }
        if (command.stepIndex == 0) {
            requireWithinOneLot(order.quantity.toLong() * piece.perKit, step.excessDone + step.excessLost, extra)
        } else {
            ensureNoConflict(extra <= step.excessAvailable) { "Excedente acima do disponível nesta etapa (${step.excessAvailable})" }
        }
        val last = command.stepIndex == piece.steps.lastIndex
        ensureNoConflict(command.excess == 0 || last || command.excessTo != null) {
            "Escolha se o excedente segue para a próxima etapa ou vai para o estoque"
        }
        ensureNoConflict(!last || command.excessTo != ExcessDestination.NEXT) { "Na última etapa o excedente vai para o estoque" }
        // Não há estoque de produto intermediário pela metade: pronto, ele entra pela conferência ([RoutingProgress.readyExcess]).
        ensureNoConflict(!order.producesIntermediateProduct || last || command.excessTo != ExcessDestination.STOCK) {
            "O excedente do produto intermediário só vai ao estoque pronto"
        }
    }

    /**
     * O teto do excedente é um [lot] na OS inteira (decisão de 30/12/2026): o [reported] nos apontamentos vivos da primeira etapa
     * da peça, com as perdidas, mais o [extra] deste.
     */
    private fun requireWithinOneLot(lot: Long, reported: Long, extra: Long) {
        val room = maxOf(0, lot - reported)
        ensureNoConflict(extra <= room) {
            "Excedente acima do lote da peça ($lot): " + when (room) {
                0L -> "já não cabe nenhuma peça nesta OS"
                1L -> "ainda cabe 1 peça nesta OS"
                else -> "ainda cabem $room peças nesta OS"
            }
        }
    }
}
