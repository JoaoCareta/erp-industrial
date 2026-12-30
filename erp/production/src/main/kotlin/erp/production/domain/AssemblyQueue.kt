package erp.production.domain

import erp.production.api.StageReport

/**
 * A fila da 1ª etapa do roteiro do produto: os kits que ela tomou, os que foram ao terceiro e os que ainda esperam nela, contados
 * das peças da OS e das separações ([SeparatedKits]).
 */
internal object AssemblyQueue {
    /**
     * Os kits que a 1ª etapa do roteiro do produto tomou: os concluídos ou perdidos nela pelos [reports] (R2-03) e os que o
     * terceiro recebeu para fazê-la; sem o roteiro, zero.
     */
    fun taken(work: OrderInWork, reports: List<StageReport>): Long =
        reported(work.order, reports) + PartnerWork.firstStep(work).sumOf { it.sent }

    /** Os kits que a fábrica apontou na 1ª etapa do roteiro do produto. */
    fun reported(order: ProductionOrder, reports: List<StageReport>) =
        reports.filter { !it.reversed && it.pieceIndex == order.pieces.size && it.stepIndex == 0 }.sumOf { it.quantity.toLong() + it.lost }

    /** Os kits que saíram da fila da 1ª etapa: os que ela tomou ([taken]) e os mandados ao terceiro na remessa por kit. */
    fun out(work: OrderInWork, reports: List<StageReport>) = taken(work, reports) + work.partner.sentKits

    /**
     * Dos kits mandados ao terceiro, os que saíram da fila da 1ª etapa do produto: até os separados que esperavam nela, das
     * [separated] unidades que ela recebeu, mais os [kits] que as peças da OS fecharam, sem os que a etapa já tomou. Os outros
     * foram antes de haver peça pronta, ou no complemento sem kit na fila: o terceiro monta com as dele, e os que a OS fechar
     * depois saem por eles.
     */
    fun sent(work: OrderInWork, reports: List<StageReport>, kits: Long, separated: Long): Long {
        if (work.partner.sentKits == 0L) return 0
        val waiting = SeparatedKits.used(work.separations, out(work, reports)).values.sum() - taken(work, reports)
        return (minOf(waiting, separated) + kits).coerceIn(0, work.partner.sentKits)
    }

    /** Os kits que foram ao terceiro sem sair da fila da 1ª etapa do produto ([sent]). */
    fun unbacked(work: OrderInWork, reports: List<StageReport>): Long {
        val kits = RoutingProgress.kits(work, reports)
        val separated = minOf(SeparatedKits.of(work.separations), maxOf(0, work.order.quantity - kits))
        return work.partner.sentKits - sent(work, reports, kits, separated)
    }

    /** A 1ª etapa do roteiro do produto ([steps]) com os kits [entering] das separações que ainda esperam nela ("N do estoque"). */
    fun waiting(work: OrderInWork, reports: List<StageReport>, entering: Long, steps: List<StepBalance>): List<StepBalance> {
        val first = steps.first()
        val waiting = entering - SeparatedKits.used(work.separations, out(work, reports)).values.sum()
        return listOf(first.copy(fromStock = waiting.coerceIn(0, maxOf(0, first.available)))) + steps.drop(1)
    }

    /**
     * Os kits que já saíram da fila da 1ª etapa quando a separação é feita. Os que ainda estão com o terceiro sem peças da OS
     * ([unbacked]) ficam de fora: a separação nova sai por eles.
     */
    fun before(work: OrderInWork, reports: List<StageReport>): Int =
        (out(work, reports) - minOf(unbacked(work, reports), work.partner.awayKits)).toInt()
}
