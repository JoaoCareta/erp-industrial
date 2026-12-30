package erp.stock.application

import erp.engineering.api.CatalogEntry
import erp.engineering.api.CatalogLookup
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.StockCatalog
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.planning.PartBalance
import erp.stock.api.planning.PartStock
import erp.stock.api.production.CompletedParts
import erp.stock.api.production.OrderNumbers
import erp.stock.api.production.OrderParts
import erp.stock.domain.PartAdjustment
import erp.stock.domain.PartBalances
import erp.stock.domain.PartDetail
import erp.stock.domain.PartMove
import erp.stock.domain.PartSheets
import erp.stock.domain.PartStages
import erp.stock.domain.PartStockRow
import erp.stock.domain.StagedStock
import erp.stock.domain.inStock
import erp.stock.domain.partRows
import erp.stock.domain.partSheets
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * O estoque de peças: as concluídas no roteiro (da Produção), os lançamentos manuais (inventário, reserva, perda, estorno) e
 * o efeito das separações; fora da pronta, os movimentos por etapa (ADR 0017). A conta da peça serializa os lançamentos e as
 * separações da mesma peça.
 */
@Service
class PartStockService(
    private val catalog: CatalogLookup,
    private val stockCatalog: StockCatalog,
    private val sheets: ProductionCatalog,
    private val separations: Separations,
    private val movements: PieceMovements,
    private val completed: CompletedParts,
    private val moves: PartMoves,
) : PartStock {
    /** O saldo de cada peça ([PartBalances.all]); com [parts], só o delas, com os lançamentos e as separações lidos só delas. */
    override fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>?): Map<UUID, PartBalance> =
        balances(completed.completed(group, plant), plant, parts)

    private fun balances(made: Map<UUID, OrderParts>, plant: PlantId, parts: Set<UUID>?) =
        PartBalances.all(made, movements.totals(plant, parts), separations.effects(plant, parts), parts)

    /**
     * Peças ativas e as inativas com movimento na fábrica, com o saldo pronto, as etapas e onde são usadas; cada leitura uma
     * vez, nunca por peça. O custo médio só com [costs].
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(group: GroupId, plant: PlantId, costs: Boolean): List<PartStockRow> {
        val balances = balances(group, plant, null)
        val staged = staged(plant, null, costs)
        return partRows(stockCatalog.parts(group, balances.keys + staged.parts), balances, sheets(group).uses, staged)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(group: GroupId, plant: PlantId, part: UUID, cursor: String?, costs: Boolean): PartDetail =
        detail(group, plant, catalog.part(group, part), sheets(group), cursor, costs)

    /**
     * Peça de fora do grupo: 404 antes de travar; as fichas do "Usada em" e das etapas também são lidas antes da trava. A OS de
     * onde a peça perdida saiu é travada antes da peça. O livro, lido sob a trava, reconhece a repetição antes de conferir a etapa
     * e o saldo: ela devolve o detalhe sem gravar nem publicar.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun move(group: GroupId, plant: PlantId, part: UUID, move: PartMove, actor: Actor, costs: Boolean): PartDetail {
        move.requireOrderOnlyInLoss()
        val entry = catalog.part(group, part)
        val routes = sheets(group)
        val orders = moves.lock(plant, move)
        separations.touchParts(plant, listOf(part))
        val ledger = movements.ledger(plant, move.keys(), setOf(part))
        ledger.requireStage(move, routes.stages[part].orEmpty())
        val made = completed.completed(group, plant)
        val ready = balances(made, plant, setOf(part))[part]
        val current = PartStages.current(part, move.stage, ready, ledger.totals)
        val taken = ledger.fromOrder(move, made[part]?.holders.orEmpty().inStock(current))
        val (event, isNew) = ledger.move(move, current, taken)
        if (isNew) moves.record(group, plant, event, taken, ledger, orders, actor)
        return detail(group, plant, entry, routes, null, costs)
    }

    /**
     * O ajuste do administrador (ADR 0055), com as mesmas leituras e travas do lançamento manual. Não mexe no que as OS guardam: abaixo
     * do reservado, o delas incluído, o livre fica negativo.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun adjust(group: GroupId, plant: PlantId, adjustment: PartAdjustment, actor: Actor) {
        val part = adjustment.partId
        val entry = catalog.part(group, part)
        val stages = sheets(group).stages[part].orEmpty()
        separations.touchParts(plant, listOf(part))
        val ledger = movements.ledger(plant, setOf(adjustment.id), setOf(part))
        val current = PartStages.current(part, adjustment.stage, balances(group, plant, setOf(part))[part], ledger.totals)
        val (event, isNew) = ledger.adjust(adjustment, stages, current.physical)
        if (isNew) moves.adjust(group, plant, entry.name, adjustment, event, actor)
    }

    /**
     * O "Usada em" e as etapas ([partSheets]) com os cabeçalhos das versões publicadas e os produtos ativos que podem ter
     * kits ([StockCatalog.finishedProducts]); os corpos, só das versões que o domínio escolhe, numa leitura.
     */
    private fun sheets(group: GroupId): PartSheets {
        val active = stockCatalog.finishedProducts(group, emptySet()).mapTo(HashSet()) { it.id }
        return partSheets(sheets.products(group), active) { sheets.sheets(group, it) }
    }

    /** As etapas e o custo médio de [parts] (todas, quando nulo); o domínio esconde o custo sem [costs]. */
    private fun staged(plant: PlantId, parts: Set<UUID>?, costs: Boolean) =
        StagedStock(movements.stages(plant, parts), movements.averages(plant, parts), costs)

    private fun detail(group: GroupId, plant: PlantId, part: CatalogEntry, routes: PartSheets, cursor: String?, costs: Boolean) =
        PartDetail.of(
            part,
            completed.completed(group, plant)[part.id],
            movements.byKind(plant, part.id),
            separations.effects(plant, setOf(part.id))[part.id],
            routes,
            staged(plant, setOf(part.id), costs),
            movements.page(plant, part.id, cursor),
        )
}

/**
 * O detalhe da peça que a tela recebe: o de [PartStockService], com o número da OS de cada movimento de sistema do histórico
 * ([OrderNumbers]), numa leitura só por página.
 */
@Service
class NumberedPartStock(private val parts: PartStockService, private val orders: OrderNumbers) {
    fun detail(group: GroupId, plant: PlantId, part: UUID, cursor: String?, costs: Boolean): PartDetail =
        numbered(plant, parts.detail(group, plant, part, cursor, costs))

    fun move(group: GroupId, plant: PlantId, part: UUID, move: PartMove, actor: Actor, costs: Boolean): PartDetail =
        numbered(plant, parts.move(group, plant, part, move, actor, costs))

    private fun numbered(plant: PlantId, detail: PartDetail) = detail.numbered(orders.numbers(plant, detail.orderIds()))
}
