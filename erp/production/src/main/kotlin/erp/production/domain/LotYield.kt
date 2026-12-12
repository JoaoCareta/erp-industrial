package erp.production.domain

import erp.production.api.StageReport

/** O que o lote de uma OS ainda entrega, para a conferência (dia na fábrica, A2-20). */
object LotYield {
    /**
     * Unidades do lote que o roteiro ainda entrega: o lote menos o que se perdeu nele. Em cada peça, o que sobrou dela no lote
     * dividido pela quantidade por unidade, valendo a mais atrasada; o kit perdido no roteiro do produto sai uma vez. A perda
     * no terceiro conta como a dos apontamentos (R1-07); a do excedente não conta: o excedente é além do lote.
     */
    fun attainable(order: ProductionOrder, reports: List<StageReport>): Long {
        val lost = reports.filterNot { it.reversed }.groupBy { it.pieceIndex }.mapValues { (_, work) -> work.sumOf { it.lost.toLong() } }
        val lot = order.quantity.toLong()
        val kits = order.pieces.withIndex().filter { (_, piece) -> piece.steps.isNotEmpty() && piece.perKit > 0 }
            .minOfOrNull { (index, piece) ->
                (lot * piece.perKit - (lost[index] ?: 0) - PartnerWork.lost(order, index)) / piece.perKit
            } ?: lot
        return (kits - (lost[order.pieces.size] ?: 0)).coerceAtLeast(0)
    }
}
