package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.PartBalance
import erp.stock.api.PartMoved
import erp.stock.api.PartStock
import erp.stock.api.PartStockEntries
import erp.stock.api.StockedParts
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartStages
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Motivo gravado no movimento do excedente que o apontamento põe no estoque. */
const val EXCESS_ENTRY_REASON = "Excedente do apontamento"

/** Motivo gravado no movimento que desfaz o excedente no estorno do apontamento. */
const val EXCESS_REVERSAL_REASON = "Estorno do apontamento"

/** Motivo gravado na devolução das peças do estoque que a OS não usou. */
const val GIVE_BACK_REASON = "Devolução no encerramento da OS"

/**
 * As peças que a Produção põe no estoque (o excedente) e tira dele (o estorno do apontamento), na transação de quem chama,
 * depois da trava da OS; a conta da peça trava antes de ler o saldo, como no lançamento manual.
 */
@Service
class PartEntryService(
    private val assembly: AssemblyStock,
    private val movements: PieceMovements,
    private val stock: PartStock,
    private val events: ApplicationEventPublisher,
) : PartStockEntries {
    /** O `EXCESS` de id igual ao apontamento, com a etapa, a OS e o custo; a entrada não tira do livre, que não decide. */
    @Transactional(propagation = MANDATORY)
    override fun stock(plant: PlantId, parts: StockedParts, actor: Actor) {
        assembly.lockParts(plant, listOf(parts.partId))
        val move = with(parts) {
            PartMove(request, partId, PartMoveKind.EXCESS, quantity, EXCESS_ENTRY_REASON, null, stage, unitCost, orderId)
        }
        record(plant, move, PartBalance(), actor)
    }

    /**
     * Trava as peças uma vez, confere o livre ([PartStages.requireReversible]) e grava o `REVERSAL` de id [reversal] com origem
     * no `EXCESS` e a OS dele. Sem peças a tirar, nada a fazer.
     */
    @Transactional(propagation = MANDATORY)
    override fun reverse(group: GroupId, plant: PlantId, completed: Map<UUID, Long>, excess: StockedParts?, reversal: UUID, actor: Actor) {
        val parts = PartStages.reversed(completed, excess)
        if (parts.isEmpty()) return
        assembly.lockParts(plant, parts)
        val ready = stock.balances(group, plant, parts)
        val staged = movements.stages(plant, parts)
        PartStages.requireReversible(completed, excess, ready, staged)
        undo(plant, excess ?: return, reversal, PartStages.current(excess.stage, ready[excess.partId], staged), actor)
    }

    /**
     * Um `GIVE_BACK` por devolução, com a etapa, a OS e o custo da reserva; trava as peças uma vez, em ordem. A entrada não
     * tira do livre, que não decide.
     */
    @Transactional(propagation = MANDATORY)
    override fun giveBack(plant: PlantId, parts: List<StockedParts>, actor: Actor) {
        if (parts.isEmpty()) return
        val ids = parts.map { it.partId }.distinct()
        assembly.lockParts(plant, ids)
        val known = movements.forMoves(plant, parts.map { it.request }, ids).toMutableList()
        parts.mapNotNull { giveBack(plant, it, known, actor) }.distinct().forEach(events::publishEvent)
    }

    /** O `GIVE_BACK` de [returned] sobre os movimentos [known], que ganham o novo; nulo na repetição. */
    private fun giveBack(plant: PlantId, returned: StockedParts, known: MutableList<PartEvent>, actor: Actor): PartMoved? {
        val move = with(returned) {
            PartMove(request, partId, PartMoveKind.GIVE_BACK, quantity, GIVE_BACK_REASON, null, stage, unitCost, orderId)
        }
        val (event, isNew) = PartLedger(known.toList()).move(move, PartBalance())
        if (!isNew) return null
        movements.insert(plant, event, actor)
        known += event
        return PartMoved(plant, move.partId, move.stage)
    }

    /** O `REVERSAL` de id [reversal] que desfaz o `EXCESS` do [source], com a OS dele. */
    private fun undo(plant: PlantId, source: StockedParts, reversal: UUID, current: PartBalance, actor: Actor) {
        val move = with(source) {
            PartMove(reversal, partId, PartMoveKind.REVERSAL, quantity, EXCESS_REVERSAL_REASON, request, stage, orderId = orderId)
        }
        record(plant, move, current, actor)
    }

    private fun record(plant: PlantId, move: PartMove, current: PartBalance, actor: Actor) {
        val (event, isNew) = PartLedger(movements.forMove(plant, move.id, move.partId)).move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            events.publishEvent(PartMoved(plant, move.partId, move.stage))
        }
    }
}
