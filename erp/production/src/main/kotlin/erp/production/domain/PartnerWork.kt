package erp.production.domain

import erp.production.api.PartnerStep
import erp.production.api.StageReport
import erp.shared.kernel.ensureNotNull
import java.util.UUID

/**
 * O terceiro faz uma etapa da peça (dia na fábrica, R1-07, decisão de 11/12/2026): as peças mandadas ([ProductionOrder.partnerSteps])
 * saem do disponível da etapa; as devolvidas contam como concluídas nela, sem operador, sem minutos e sem baixa de material, e
 * seguem para a próxima etapa ou, na última, para os kits da própria OS; as perdidas lá são perda da etapa. A OS nunca passa
 * do lote.
 */
object PartnerWork {
    /**
     * O saldo do lote da etapa [step] da peça [piece]: o que chegou ([arrived], com as [fromStock] do estoque) menos os
     * apontamentos vivos [work] e o que foi ao terceiro nela.
     */
    internal fun lot(order: ProductionOrder, piece: Int, step: Int, arrived: Long, work: List<StageReport>, fromStock: Long): StepBalance {
        val partner = order.partnerSteps.filter { it.pieceIndex == piece && it.stepIndex == step }
        val done = work.sumOf { it.quantity.toLong() } + partner.sumOf { it.returned }
        val lost = work.sumOf { it.lost.toLong() } + partner.sumOf { it.lost }
        val away = partner.sumOf { it.sent - it.returned - it.lost }
        return StepBalance(arrived - done - lost - away, done, lost, fromStock = fromStock, withPartner = away)
    }

    /** As peças do lote que esperam na etapa: o que a remessa por etapa e o complemento ainda podem mandar ao terceiro. */
    fun waiting(order: ProductionOrder, reports: List<StageReport>, piece: Int, step: Int): Long =
        ensureNotNull(RoutingProgress.balances(order, reports).take(order.pieces.size).getOrNull(piece)?.getOrNull(step)) {
            "Etapa ausente no roteiro da peça"
        }.available

    /** A perda no terceiro da peça [piece], somada das etapas dela: conta como a perda dos apontamentos. */
    fun lost(order: ProductionOrder, piece: Int): Long = order.partnerSteps.filter { it.pieceIndex == piece }.sumOf { it.lost }

    /**
     * As devolvidas de cada OS ([partner], por OS) como avanço das etapas delas: somadas aos apontamentos, contam como
     * produzidas na última etapa da peça e os kits as usam ([ProductionOrder.completedParts]). A remessa por kit não é etapa.
     */
    fun progress(partner: Map<UUID, List<PartnerStep>>): List<StepTotal> = partner.flatMap { (order, steps) ->
        steps.filter { it.returned > 0 && !wholeKit(it) }.map { StepTotal(order, it.pieceIndex, it.stepIndex, it.returned) }
    }

    /** A remessa por kit chega na peça -1, o kit inteiro, como Terceiros a grava; as outras são etapas de uma peça. */
    fun wholeKit(step: PartnerStep): Boolean = step.pieceIndex < 0

    /** Os kits que a remessa por kit mandou ([ProductionOrder.sentKits]) de cada OS de [partner]. */
    fun sentKits(partner: Map<UUID, List<PartnerStep>>): Map<UUID, Long> =
        partner.mapValues { (_, steps) -> steps.filter(::wholeKit).sumOf { it.sent } }

    /** Há peças desta OS fisicamente com terceiros numa etapa: o encerramento espera a devolução ou a perda delas. */
    fun pending(order: ProductionOrder): Boolean = order.partnerSteps.any { it.sent > it.returned + it.lost }
}
