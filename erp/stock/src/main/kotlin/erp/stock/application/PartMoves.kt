package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.HeldLoss
import erp.stock.api.HeldParts
import erp.stock.api.PartBalance
import erp.stock.api.PartMoved
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Grava o lançamento manual de uma peça. A pronta que quebra enquanto uma OS aberta a guarda também é perda (decisão de
 * 30/12/2026): ela leva primeiro as livres e, no que passa delas, as que as OS guardam ([HeldParts]). O histórico mostra a saída
 * da OS (`LEFTOVER`) antes da perda, e o estorno da perda devolve a peça à OS (`ALLOCATE`); nenhum dos dois mexe no físico.
 */
@Component
class PartMoves(private val held: HeldParts, private val movements: PieceMovements, private val events: ApplicationEventPublisher) {
    /** Trava as OS que o [move] pode mudar, antes da peça: as que a guardam, na perda, e as que a perderam, no estorno. */
    @Transactional(propagation = MANDATORY)
    fun lock(group: GroupId, plant: PlantId, move: PartMove): List<UUID> =
        if (move.reachesHeld()) held.lock(group, plant, move.partId, move.origin) else emptyList()

    /** O [move] sobre o saldo [current], com o que ele tira das [orders] travadas ou lhes devolve; a repetição não grava nada. */
    @Transactional(propagation = MANDATORY)
    fun record(group: GroupId, plant: PlantId, move: PartMove, orders: List<UUID>, current: PartBalance, actor: Actor) {
        val known = movements.forMove(plant, move.id, move.partId)
        val taken = taken(group, plant, move, orders, PartLedger(known).beyondFree(move, current))
        val (event, isNew) = PartLedger(known).move(move, current.released(taken.sumOf { it.quantity }))
        if (!isNew) return
        val leaving = taken.map { PartLedger(known).move(it, PartBalance()).first }
        val returning = returned(plant, event, orders).map { PartLedger(known + event).move(it, PartBalance()).first }
        (leaving + event + returning).forEach { movements.insert(plant, it, actor) }
        events.publishEvent(PartMoved(plant, group, move.partId, move.stage))
    }

    /** A saída das [quantity] peças que a perda [move] leva das [orders]; sem nenhuma além do livre, a Produção não é chamada. */
    private fun taken(group: GroupId, plant: PlantId, move: PartMove, orders: List<UUID>, quantity: Int): List<PartMove> {
        if (quantity == 0) return emptyList()
        return held.lose(group, plant, HeldLoss(move.partId, move.id, quantity), orders).map { (order, lost) ->
            val reason = "Perda de peça que a OS guardava"
            PartMove(keyOf(move.id, order), move.partId, PartMoveKind.LEFTOVER, lost, reason, null, orderId = order)
        }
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
