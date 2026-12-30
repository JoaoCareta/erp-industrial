package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.HeldLoss
import erp.stock.api.production.HeldParts
import erp.stock.api.production.PartHolder
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Grava o lançamento manual de uma peça. A pronta que quebra enquanto uma OS aberta a guarda sai da OS que quem lança escolhe
 * ([PartMove.orderId], [HeldParts]); sem OS, das livres. O histórico mostra a saída da OS (`LEFTOVER`) antes da perda, e o estorno
 * da perda devolve a peça à OS (`ALLOCATE`); nenhum dos dois mexe no físico.
 */
@Component
class PartMoves(private val held: HeldParts, private val movements: PieceMovements, private val movedParts: MovedParts) {
    /** Trava as OS que o [move] pode mudar, antes da peça: a de onde ela saiu, na perda, e as que a perderam, no estorno. */
    @Transactional(propagation = MANDATORY)
    fun lock(plant: PlantId, move: PartMove): List<UUID> =
        if (move.reachesHeld()) held.lock(plant, move.orderId, move.origin) else emptyList()

    /**
     * O [move] sobre o saldo [current], com o que ele tira da OS dele, entre as [holders], ou devolve às [orders] travadas; a
     * repetição não grava nada.
     */
    @Transactional(propagation = MANDATORY)
    fun record(
        group: GroupId,
        plant: PlantId,
        move: PartMove,
        orders: List<UUID>,
        current: PartBalance,
        holders: List<PartHolder>,
        actor: Actor,
    ) {
        val known = movements.forMove(plant, move.id, move.partId)
        val taken = PartLedger(known).fromOrder(move, holders)
        val (event, isNew) = PartLedger(known).move(move, current.released(taken))
        if (!isNew) return
        val leaving = listOfNotNull(leaving(group, plant, move, taken)).map { PartLedger(known).move(it, PartBalance()).first }
        val returning = returned(plant, event, orders).map { PartLedger(known + event).move(it, PartBalance()).first }
        (leaving + event + returning).forEach { movements.insert(plant, it, actor) }
        movedParts.announce(group, plant, listOf(event))
    }

    /** A saída das [quantity] peças que a perda [move] leva da OS dela; a que sai das livres não chama a Produção. */
    private fun leaving(group: GroupId, plant: PlantId, move: PartMove, quantity: Int): PartMove? {
        val order = move.orderId?.takeIf { quantity > 0 } ?: return null
        held.lose(group, plant, HeldLoss(move.partId, move.id, quantity, order))
        val reason = "Perda de peça que a OS guardava"
        return PartMove(keyOf(move.id, order), move.partId, PartMoveKind.LEFTOVER, quantity, reason, null, orderId = order)
    }

    /** A volta às [orders] do que a perda desfeita pelo [event] tirou delas; fora do estorno, nenhuma. */
    private fun returned(plant: PlantId, event: PartEvent, orders: List<UUID>): List<PartMove> {
        val loss = event.origin ?: return emptyList()
        return held.restore(plant, loss, event.id, orders).map { (order, back) ->
            val reason = "Perda estornada: a peça volta para a OS"
            PartMove(keyOf(event.id, order), event.partId, PartMoveKind.ALLOCATE, back, reason, null, orderId = order)
        }
    }

    /** A chave do movimento da [order], refeita da chave da perda ou do estorno. */
    private fun keyOf(move: UUID, order: UUID) = UUID.nameUUIDFromBytes("held:$move:$order".toByteArray())
}
