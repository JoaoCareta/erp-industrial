package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.planning.PartBalance
import erp.stock.api.planning.PartStock
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockPart
import erp.stock.api.production.StockedParts
import erp.stock.domain.Allocation
import erp.stock.domain.PartEvent
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartStageTotal
import erp.stock.domain.PartStages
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

/** Motivo gravado na sobra do lote que o encerramento da OS devolve à oferta. */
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
    private val assembly: AssemblyStockService,
    private val movements: PieceMovements,
    private val stock: PartStock,
    private val movedParts: MovedParts,
) : PartStockEntries {
    /** O `EXCESS` de id igual ao apontamento, com a etapa, a OS e o custo; a entrada não tira do livre, que não decide. */
    @Transactional(propagation = MANDATORY)
    override fun stock(group: GroupId, plant: PlantId, parts: StockedParts, actor: Actor) {
        assembly.lockParts(plant, listOf(parts.partId))
        val move = with(parts) {
            PartMove(request, partId, PartMoveKind.EXCESS, quantity, EXCESS_ENTRY_REASON, null, stage, unitCost, orderId)
        }
        record(group, plant, move, movements.ledger(plant, move.keys(), setOf(parts.partId)), PartBalance(), actor)
    }

    /**
     * Trava as peças uma vez, confere o livre ([PartStages.requireReversible]) e grava o `REVERSAL` de id [reversal] com origem
     * no `EXCESS` e a OS dele. Sem peças a tirar, nada a fazer.
     */
    @Transactional(propagation = MANDATORY)
    override fun reverse(
        group: GroupId,
        plant: PlantId,
        completed: Map<UUID, Long>,
        excess: StockedParts?,
        reversal: UUID,
        actor: Actor,
        held: Map<UUID, Long>,
    ) {
        val parts = PartStages.reversed(completed, excess)
        if (parts.isEmpty()) return
        assembly.lockParts(plant, parts)
        val ready = stock.balances(group, plant, parts)
        val ledger = movements.ledger(plant, setOfNotNull(reversal, excess?.request), parts)
        PartStages.requireReversible(completed, excess, ready, ledger.totals, held)
        val move = undoing(excess ?: return, reversal)
        record(group, plant, move, ledger, PartStages.current(move.partId, move.stage, ready[move.partId], ledger.totals), actor)
    }

    /**
     * Um `GIVE_BACK` por devolução, com a etapa, a OS e o custo da reserva, e um `LEFTOVER` por sobra do lote, e as separações
     * canceladas ([AssemblyStockService.close]), num aviso só.
     */
    @Transactional(propagation = MANDATORY)
    override fun giveBack(
        group: GroupId,
        plant: PlantId,
        order: UUID,
        parts: List<StockedParts>,
        leftovers: List<StockedParts>,
        actor: Actor,
    ) {
        val entries = parts.map { it to PartMoveKind.GIVE_BACK } + leftovers.map { it to PartMoveKind.LEFTOVER }
        movedParts.announce(group, plant, entered(plant, entries, actor), assembly.close(plant, order))
    }

    /** Trava as peças das [entries] uma vez, em ordem, e grava as que faltam. A entrada não tira do livre, que não decide. */
    private fun entered(plant: PlantId, entries: List<Pair<StockedParts, PartMoveKind>>, actor: Actor): List<PartEvent> {
        if (entries.isEmpty()) return emptyList()
        val ids = entries.mapTo(HashSet()) { it.first.partId }
        assembly.lockParts(plant, ids)
        var ledger = movements.ledger(plant, entries.map { it.first.request }, ids)
        return entries.mapNotNull { (returned, kind) ->
            val (event, isNew) = ledger.move(closing(returned, kind), PartBalance())
            event.takeIf { isNew }?.also {
                movements.insert(plant, it, actor)
                ledger += it
            }
        }
    }

    private fun closing(returned: StockedParts, kind: PartMoveKind) = with(returned) {
        PartMove(request, partId, kind, quantity, CLOSURE_REASONS.getValue(kind), null, stage, unitCost, orderId)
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
        var ledger = movements.ledger(plant, emptyList(), parts)
        return allocations(needs, ready, ledger.totals).map { allocation ->
            val event = allocate(allocation, ledger, ready[allocation.need.partId])
            movements.insert(plant, event, actor)
            ledger += event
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

    /** O `ALLOCATE` da [allocation] sobre o [ledger] e o saldo pronto da peça ([ready]), pelo custo médio atual da peça·etapa. */
    private fun allocate(allocation: Allocation, ledger: PartLedger, ready: PartBalance?): PartEvent = with(allocation) {
        val move = PartMove(
            UUID.randomUUID(), need.partId, PartMoveKind.ALLOCATE, quantity, AUTO_RESERVATION_REASON, null, target.stage,
            ledger.average(need.partId, target.stage), need.orderId,
        )
        ledger.move(move, PartStages.current(need.partId, target.stage, ready, ledger.totals)).first
    }

    /** O `REVERSAL` de id [reversal] que desfaz o `EXCESS` do [source], com a OS dele. */
    private fun undoing(source: StockedParts, reversal: UUID) = with(source) {
        PartMove(reversal, partId, PartMoveKind.REVERSAL, quantity, EXCESS_REVERSAL_REASON, request, stage, orderId = orderId)
    }

    private fun record(group: GroupId, plant: PlantId, move: PartMove, ledger: PartLedger, current: PartBalance, actor: Actor) {
        val (event, isNew) = ledger.move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            movedParts.announce(group, plant, listOf(event))
        }
    }
}
