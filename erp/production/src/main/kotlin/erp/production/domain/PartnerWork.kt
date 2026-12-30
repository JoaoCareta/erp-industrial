package erp.production.domain

import erp.production.api.PartnerStep
import erp.shared.kernel.StepTarget
import erp.shared.kernel.ensureNotNull

/**
 * O terceiro faz uma etapa da peça ou do produto: as mandadas ([PartnerProgress.steps]) saem do disponível da etapa; as
 * devolvidas contam como concluídas nela, sem operador, sem minutos e sem baixa de material, e seguem para a próxima etapa ou, na
 * última, para os kits da própria OS; as perdidas lá são perda da etapa. A OS nunca passa do lote.
 */
object PartnerWork {
    /**
     * O saldo do lote da etapa [step] da peça [piece]: o que chegou ([arrived], com as [fromStock] do estoque) menos os
     * apontamentos vivos [reported] e o que foi ao terceiro nela.
     */
    internal fun lot(work: OrderInWork, piece: Int, step: Int, arrived: Long, reported: List<StageReport>, fromStock: Long): StepBalance {
        val partner = work.partner.steps.filter { work.order.indexed(it.target) == piece to step }
        val done = reported.sumOf { it.quantity.toLong() } + partner.sumOf { it.returned }
        val lost = reported.sumOf { it.lost.toLong() } + partner.sumOf { it.lost }
        val away = partner.sumOf { it.sent - it.returned - it.lost }
        return StepBalance(arrived - done - lost - away, done, lost, fromStock = fromStock, withPartner = away)
    }

    /**
     * As peças do lote, ou os kits na etapa do produto, que esperam na etapa [target]: o que a remessa por etapa e o complemento
     * ainda podem mandar ao terceiro. No kit inteiro, os kits em que ele faz todas ([sendableKits]).
     */
    fun waiting(work: OrderInWork, reports: List<StageReport>, target: StepTarget): Long {
        val (piece, step) = work.order.indexed(target) ?: return sendableKits(work, reports)
        return ensureNotNull(RoutingProgress.balances(work, reports).getOrNull(piece)?.getOrNull(step)) {
            "Etapa ausente no roteiro da peça"
        }.available
    }

    /**
     * A perda no terceiro da peça [piece] (ou do produto, no índice depois delas), somada das etapas dela: conta como a perda dos
     * apontamentos.
     */
    fun lost(work: OrderInWork, piece: Int): Long =
        work.partner.steps.filter { work.order.indexed(it.target)?.first == piece }.sumOf { it.lost }

    /**
     * As devolvidas da [order] ([partner]) como avanço das etapas delas: somadas aos apontamentos, contam como produzidas na
     * última etapa da peça e os kits as usam ([ProductionOrder.completedParts]). A remessa por kit não é etapa.
     */
    fun progress(order: ProductionOrder, partner: List<PartnerStep>): List<StepTotal> = partner.filter { it.returned > 0 }.mapNotNull {
        order.indexed(it.target)?.let { (piece, step) -> StepTotal(order.id, piece, step, it.returned) }
    }

    /**
     * Os kits da OS que ainda podem ir ao terceiro: os do lote que a 1ª etapa do roteiro do produto não tomou e que ainda não
     * foram a ele ([PartnerProgress.sentKits]).
     */
    fun sendableKits(work: OrderInWork, reports: List<StageReport>): Long =
        work.order.quantity - AssemblyQueue.taken(work, reports) - work.partner.sentKits

    /** O que terceiros fazem na 1ª etapa do roteiro do produto: os kits mandados a ela saem da fila no envio. */
    fun firstStep(work: OrderInWork): List<PartnerStep> = work.partner.steps.filter { it.target == StepTarget.Product(0) }

    /** O terceiro devolveu peças da última etapa delas numa OS sem roteiro do produto: elas podem completar kits ao chegar. */
    fun completesKits(work: OrderInWork): Boolean = work.order.productSteps.isEmpty() &&
        work.partner.steps.any { it.returned > 0 && work.order.completesPiece(it.target) }

    /** A etapa é a última de uma peça da OS. */
    private fun ProductionOrder.completesPiece(target: StepTarget) =
        target is StepTarget.Piece && target.step == pieces.getOrNull(target.index)?.steps?.lastIndex

    /** As etapas com peças ou kits desta OS ainda com terceiros: o encerramento espera a devolução ou a perda deles. */
    fun pending(work: OrderInWork): List<PartnerStep> = work.partner.steps.filter { it.sent > it.returned + it.lost }
}
