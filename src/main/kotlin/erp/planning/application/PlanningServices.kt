package erp.planning.application

import erp.engineering.api.CatalogLookup
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.planning.api.AssemblyOption
import erp.planning.api.PartMoved
import erp.planning.api.PlanningQueries
import erp.planning.api.PlanningWeek
import erp.planning.domain.Capacity
import erp.planning.domain.KitPart
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEvent
import erp.planning.domain.PartLedger
import erp.planning.domain.PartMove
import erp.planning.domain.capacity
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.MaterialBalances
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

interface PieceMovements {
    fun all(plant: PlantId): List<PartEvent>

    fun totals(plant: PlantId): Map<UUID, PartBalance>

    fun insert(plant: PlantId, event: PartEvent, actor: Actor)
}

private val WEEK = Duration.ofHours(168)

/** Saldos de peças, capacidade de montagem e consumo semanal de materiais. */
@Service
class PartPlanning(
    private val sheets: ProductionCatalog,
    private val catalog: CatalogLookup,
    private val orders: ProductionOrders,
    private val assembly: AssemblyStock,
    private val materials: MaterialBalances,
    private val movements: PieceMovements,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) : PlanningQueries {
    override fun week(group: GroupId, plant: PlantId): PlanningWeek = week(group, plant, Instant.now(clock))

    /** Consumo real no intervalo (at - 168 h, at]. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun week(group: GroupId, plant: PlantId, at: Instant): PlanningWeek {
        val usage = materials.between(group, plant, at.minus(WEEK), at)
        return PlanningWeek(at, usage.rows, usage.firstConsumptionAt?.plus(WEEK))
    }

    /** Peças concluídas no roteiro, mais os movimentos manuais, menos o que as separações já montaram. */
    fun balances(group: GroupId, plant: PlantId): Map<UUID, PartBalance> {
        val completed = orders.completedParts(group, plant)
        val manual = movements.totals(plant)
        val separations = assembly.effects(plant)
        return (completed.keys + manual.keys + separations.keys).associateWith { part ->
            val current = manual[part] ?: PartBalance()
            val separated = separations[part]
            PartBalance(
                completed.getOrDefault(part, 0) + current.physical - (separated?.used ?: 0),
                current.reserved + (separated?.reserved ?: 0),
            )
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun capacity(group: GroupId, plant: PlantId, product: UUID, version: Int): Capacity =
        capacity(sheets.sheet(group, product, version).parts(), balances(group, plant))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun assembly(group: GroupId, plant: PlantId): List<AssemblyOption> {
        val balances = balances(group, plant)
        return sheets.sheets(group).filter { it.output == null }.map { sheet ->
            val capacity = capacity(sheet.parts(), balances)
            AssemblyOption(
                sheet.product.productId,
                sheet.product.name,
                sheet.product.version,
                capacity.kits,
                capacity.parts.filter { it.kits == capacity.kits }.map { it.name },
            )
        }.sortedWith(compareBy({ it.productName }, { it.productId }, { -it.version }))
    }

    fun history(plant: PlantId): List<PartEvent> = movements.all(plant)

    /** A conta da peça serializa os movimentos manuais e as separações da mesma peça. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun move(group: GroupId, plant: PlantId, move: PartMove, actor: Actor): PartEvent {
        catalog.part(group, move.partId)
        assembly.lockParts(plant, listOf(move.partId))
        val current = balances(group, plant)[move.partId] ?: PartBalance()
        val (event, isNew) = PartLedger(movements.all(plant)).move(move, current)
        if (isNew) {
            movements.insert(plant, event, actor)
            events.publishEvent(PartMoved(plant, move.partId))
        }
        return event
    }

    private fun ProductionSheet.parts() = pieces.map { KitPart(checkNotNull(it.partId), it.name, it.perKit) }
}
