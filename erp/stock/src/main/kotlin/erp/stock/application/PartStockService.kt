package erp.stock.application

import erp.engineering.api.CatalogEntry
import erp.engineering.api.CatalogLookup
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.CompletedParts
import erp.stock.api.PartBalance
import erp.stock.api.PartMoved
import erp.stock.api.PartStock
import erp.stock.domain.PartBalances
import erp.stock.domain.PartDetail
import erp.stock.domain.PartLedger
import erp.stock.domain.PartMove
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * O estoque de peças: as concluídas no roteiro (da Produção), os lançamentos manuais (inventário, reserva, perda, estorno) e
 * o efeito das separações. A conta da peça serializa os lançamentos e as separações da mesma peça.
 */
@Service
class PartStockService(
    private val catalog: CatalogLookup,
    private val assembly: AssemblyStock,
    private val movements: PieceMovements,
    private val completed: CompletedParts,
    private val events: ApplicationEventPublisher,
) : PartStock {
    /** O saldo de cada peça ([PartBalances.all]); com [parts], só o delas, com os lançamentos e as separações lidos só delas. */
    override fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>?): Map<UUID, PartBalance> =
        PartBalances.all(completed.completed(group, plant), movements.totals(plant, parts), assembly.effects(plant, parts), parts)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(group: GroupId, plant: PlantId, part: UUID, cursor: String?): PartDetail =
        detail(group, plant, catalog.part(group, part), cursor)

    /** Peça de fora do grupo: 404 antes de travar. A repetição com a mesma chave devolve o detalhe sem gravar nem publicar. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun move(group: GroupId, plant: PlantId, part: UUID, move: PartMove, actor: Actor): PartDetail {
        val entry = catalog.part(group, part)
        assembly.lockParts(plant, listOf(part))
        val current = balances(group, plant, setOf(part))[part] ?: PartBalance()
        val (event, isNew) = PartLedger(movements.forMove(plant, move.id, part)).move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            events.publishEvent(PartMoved(plant, part))
        }
        return detail(group, plant, entry, null)
    }

    private fun detail(group: GroupId, plant: PlantId, part: CatalogEntry, cursor: String?): PartDetail {
        val only = setOf(part.id)
        return PartDetail.of(
            part.id,
            part.code,
            part.name,
            completed.completed(group, plant)[part.id],
            movements.totals(plant, only)[part.id],
            assembly.effects(plant, only)[part.id],
            movements.page(plant, part.id, cursor),
        )
    }
}
