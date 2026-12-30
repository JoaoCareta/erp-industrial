package erp.production.domain

import erp.production.api.StageReport

/** O que o lote de uma OS ainda entrega, para a conferência (dia na fábrica, A2-20). */
object LotYield {
    /**
     * Unidades do lote que o roteiro ainda entrega: o lote menos o que se perdeu nele. Em cada peça, o que sobrou dela no lote
     * dividido pela quantidade por unidade, valendo a mais atrasada; o kit perdido no roteiro do produto sai uma vez. A perda
     * no terceiro conta como a dos apontamentos (R1-07); a do excedente não conta: o excedente é além do lote.
     */
    fun attainable(work: OrderInWork, reports: List<StageReport>): Long {
        val order = work.order
        val lost = reports.filterNot { it.reversed }.groupBy { it.pieceIndex }.mapValues { (_, all) -> all.sumOf { it.lost.toLong() } }
        val lot = order.quantity.toLong()
        val kits = order.routedPieces().fold(lot) { least, (index, piece) ->
            minOf(least, (lot * piece.perKit - lost.getOrDefault(index, 0L) - PartnerWork.lost(work, index)) / piece.perKit)
        }
        return (kits - (lost[order.pieces.size] ?: 0)).coerceAtLeast(0)
    }
}
