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
