package erp.production.domain

import erp.shared.kernel.ensureNoConflict
import erp.stock.api.production.HeldLoss
import java.time.Instant
import java.util.UUID

/**
 * Peças da linha [pieceIndex] da OS que quebraram no estoque enquanto ela as guardava: [quantity], negativa no estorno da perda;
 * [movementId] é o movimento do estoque que as tirou ou devolveu, e [at], a hora dele (nula na que ainda não foi gravada).
 */
data class LostPart(val movementId: UUID, val pieceIndex: Int, val quantity: Int, val at: Instant? = null)

/** As [quantity] peças [partId] que a OS guarda na linha [pieceIndex]. */
class HeldLine(val pieceIndex: Int, val partId: UUID, val quantity: Long)

/**
 * A perda de peça guardada por uma OS aberta (decisão de 30/12/2026): a OS passa a guardar menos, e os kits dela que dependiam da
 * peça deixam de fechar ([ProductionOrder.lost]). O lote não reabre, como na perda apontada numa etapa.
 */
object LostParts {
    /**
     * Reparte a [loss] pelas linhas que as OS guardam ([kept], por OS), na ordem dada: a da liberada por último primeiro, para a
     * que espera há mais tempo perder por último, como na reserva automática. Recusa quando elas já não guardam o bastante.
     */
    fun share(loss: HeldLoss, kept: List<Pair<UUID, List<HeldLine>>>): Map<UUID, List<LostPart>> {
        var left = loss.quantity.toLong()
        val lost = kept.associate { (order, lines) ->
            order to lines.mapNotNull { line ->
                val quantity = minOf(left, line.quantity)
                left -= quantity
                LostPart(loss.movement, line.pieceIndex, quantity.toInt()).takeIf { quantity > 0 }
            }
        }
        ensureNoConflict(left == 0L) { "O saldo da peça mudou durante o lançamento: tente de novo" }
        return lost.filterValues { it.isNotEmpty() }
    }

    /** O que a perda [loss] tirou de cada uma das [orders], de volta com a chave [reversal]; a OS fora dela não entra. */
    fun undone(orders: List<ProductionOrder>, loss: UUID, reversal: UUID): Map<UUID, List<LostPart>> = orders.associate { order ->
        order.id to order.lostParts.filter { it.movementId == loss }.map { LostPart(reversal, it.pieceIndex, -it.quantity) }
    }.filterValues { it.isNotEmpty() }

    /** Quantas peças mudaram de lugar em cada OS de [changed]. */
    fun quantities(changed: Map<UUID, List<LostPart>>): Map<UUID, Int> =
        changed.mapValues { (_, parts) -> parts.sumOf { maxOf(it.quantity, -it.quantity) } }
}
