package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.PartBalance
import erp.stock.api.PartMoved
import erp.stock.api.PartStock
import erp.stock.api.PartStockEntries
import erp.stock.api.StockNeed
import erp.stock.api.StockPart
import erp.stock.api.StockedParts
import erp.stock.domain.Allocation
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartStage
import erp.stock.domain.PartStageTotal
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

/** Motivo gravado na sobra do lote que o encerramento da OS devolve à oferta (A2-26 (2)). */
const val LEFTOVER_REASON = "Sobra do lote no encerramento da OS"

private val CLOSURE_REASONS = mapOf(PartMoveKind.GIVE_BACK to GIVE_BACK_REASON, PartMoveKind.LEFTOVER to LEFTOVER_REASON)

/** Motivo gravado na reserva automática da peça para uma OS. */
const val AUTO_RESERVATION_REASON = "Reserva automática para a OS"

/**
 * As peças que a Produção põe no estoque (o excedente, a devolução) e tira dele (o estorno do apontamento, a reserva
 * automática), na transação de quem chama, depois da trava da OS; a conta da peça trava antes de ler o saldo, como no
 * lançamento manual.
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
    override fun stock(group: GroupId, plant: PlantId, parts: StockedParts, actor: Actor) {
        assembly.lockParts(plant, listOf(parts.partId))
        val move = with(parts) {
            PartMove(request, partId, PartMoveKind.EXCESS, quantity, EXCESS_ENTRY_REASON, null, stage, unitCost, orderId)
        }
        record(group, plant, move, PartBalance(), actor)
    }

    /** O `PARTNER` de id igual à devolução do lote: pronto, com a OS e o preço do serviço; a entrada não tira do livre. */
    @Transactional(propagation = MANDATORY)
    override fun fromPartner(group: GroupId, plant: PlantId, parts: StockedParts, reason: String, actor: Actor) {
        assembly.lockParts(plant, listOf(parts.partId))
        val move = with(parts) { PartMove(request, partId, PartMoveKind.PARTNER, quantity, reason, null, null, unitCost, orderId) }
        record(group, plant, move, PartBalance(), actor)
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
        val current = PartStages.current((excess ?: return).partId, excess.stage, ready[excess.partId], staged)
        record(group, plant, undoing(excess, reversal), current, actor)
    }

    /**
     * Um `GIVE_BACK` por devolução, com a etapa, a OS e o custo da reserva, e um `LEFTOVER` por sobra do lote; trava as peças
     * uma vez, em ordem. A entrada não tira do livre, que não decide.
     */
    @Transactional(propagation = MANDATORY)
    override fun giveBack(group: GroupId, plant: PlantId, parts: List<StockedParts>, actor: Actor, leftovers: List<StockedParts>) {
        val entries = parts.map { it to PartMoveKind.GIVE_BACK } + leftovers.map { it to PartMoveKind.LEFTOVER }
        if (entries.isEmpty()) return
        val ids = entries.map { it.first.partId }.distinct()
        assembly.lockParts(plant, ids)
        val known = movements.forMoves(plant, entries.map { it.first.request }, ids).toMutableList()
        val moved = entries.mapNotNull { entry ->
            enter(plant, entry, known, actor)?.let { PartMoved(plant, group, it.partId, it.stage) }
        }
        moved.distinct().forEach(events::publishEvent)
    }

    /** O movimento da [entry] (as peças e o tipo) sobre os movimentos [known], que ganham o novo; nulo na repetição. */
    private fun enter(plant: PlantId, entry: Pair<StockedParts, PartMoveKind>, known: MutableList<PartEvent>, actor: Actor): PartEvent? {
        val (returned, kind) = entry
        val reason = CLOSURE_REASONS.getValue(kind)
        val move = with(returned) { PartMove(request, partId, kind, quantity, reason, null, stage, unitCost, orderId) }
        val (event, isNew) = PartLedger(known.toList()).move(move, PartBalance())
        if (!isNew) return null
        movements.insert(plant, event, actor)
        known += event
        return event
    }

    /**
     * Trava as peças das [needs] uma vez, em ordem, lê o saldo pronto e o das etapas e reparte o oferecível ([PartStages.allocate]):
     * um `ALLOCATE` por OS·etapa, pelo custo médio atual, que a peça leva à OS. Não publica: quem chama termina a recepção e
     * publica depois de gravar tudo.
     */
    @Transactional(propagation = MANDATORY)
    override fun offer(group: GroupId, plant: PlantId, needs: List<StockNeed>, actor: Actor): Map<UUID, List<StockPart>> {
        if (needs.isEmpty()) return emptyMap()
        val parts = needs.mapTo(sortedSetOf()) { it.partId }
        assembly.lockParts(plant, parts)
        val ready = stock.balances(group, plant, parts)
        val totals = movements.stages(plant, parts)
        val known = movements.forMoves(plant, emptyList(), parts).toMutableList()
        val allocations = allocations(needs, ready, totals)
        val moved = mutableMapOf<PartStage, Long>()
        return allocations.map { allocation ->
            val at = PartStage(allocation.need.partId, allocation.target.stage)
            val current = PartStages.current(at.partId, at.stage, ready[at.partId], totals)
            val event = allocate(allocation, known.toList(), current.copy(physical = current.physical + (moved[at] ?: 0)))
            movements.insert(plant, event, actor)
            known += event
            moved.merge(at, event.physical.toLong(), Long::plus)
            allocation.need.orderId to
                StockPart(event.id, allocation.need.pieceIndex, allocation.target.stepIndex, allocation.quantity, event.unitCost)
        }.groupBy({ it.first }, { it.second })
    }

    override fun offerable(group: GroupId, plant: PlantId, needs: List<StockNeed>): Map<UUID, List<StockPart>> {
        if (needs.isEmpty()) return emptyMap()
        val parts = needs.mapTo(sortedSetOf()) { it.partId }
        return allocations(needs, stock.balances(group, plant, parts), movements.stages(plant, parts))
            .groupBy({ it.need.orderId }) { StockPart(UUID(0, 0), it.need.pieceIndex, it.target.stepIndex, it.quantity, null) }
    }

    /** O oferecível de cada peça·etapa repartido entre as [needs], na ordem delas ([PartStages.allocate]). */
    private fun allocations(needs: List<StockNeed>, ready: Map<UUID, PartBalance>, totals: List<PartStageTotal>) = needs.groupBy {
        it.partId
    }.flatMap { (part, wanted) -> PartStages.allocate(PartStages.offerables(part, ready[part], totals), wanted) }

    /** O `ALLOCATE` da [allocation] sobre os movimentos [known] e o saldo [current], pelo custo médio atual da peça·etapa. */
    private fun allocate(allocation: Allocation, known: List<PartEvent>, current: PartBalance): PartEvent = with(allocation) {
        val average = known.lastOrNull { it.partId == need.partId && it.stage == target.stage }?.average
        val move = PartMove(
            UUID.randomUUID(), need.partId, PartMoveKind.ALLOCATE, quantity, AUTO_RESERVATION_REASON, null, target.stage, average,
            need.orderId,
        )
        PartLedger(known).move(move, current).first
    }

    /** O `REVERSAL` de id [reversal] que desfaz o `EXCESS` do [source], com a OS dele. */
    private fun undoing(source: StockedParts, reversal: UUID) = with(source) {
        PartMove(reversal, partId, PartMoveKind.REVERSAL, quantity, EXCESS_REVERSAL_REASON, request, stage, orderId = orderId)
    }

    private fun record(group: GroupId, plant: PlantId, move: PartMove, current: PartBalance, actor: Actor) {
        val (event, isNew) = PartLedger(movements.forMove(plant, move.id, move.partId)).move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            events.publishEvent(PartMoved(plant, group, move.partId, move.stage))
        }
    }
}
