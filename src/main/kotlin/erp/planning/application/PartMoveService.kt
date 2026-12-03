package erp.planning.application

import erp.engineering.api.CatalogLookup
import erp.planning.api.PartMoved
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEvent
import erp.planning.domain.PartLedger
import erp.planning.domain.PartMove
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** Movimentos manuais de peças (inventário, reserva, perda, estorno) contra o saldo calculado por [PartPlanning]. */
@Service
class PartMoveService(
    private val catalog: CatalogLookup,
    private val assembly: AssemblyStock,
    private val movements: PieceMovements,
    private val planning: PartPlanning,
    private val events: ApplicationEventPublisher,
) {
    fun history(plant: PlantId): List<PartEvent> = movements.all(plant)

    /** A conta da peça serializa os movimentos manuais e as separações da mesma peça. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun move(group: GroupId, plant: PlantId, move: PartMove, actor: Actor): PartEvent {
        catalog.part(group, move.partId)
        assembly.lockParts(plant, listOf(move.partId))
        val current = planning.balances(group, plant)[move.partId] ?: PartBalance()
        val (event, isNew) = PartLedger(movements.all(plant)).move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            events.publishEvent(PartMoved(plant, move.partId))
        }
        return event
    }
}
