package erp.planning.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningQueries
import erp.planning.api.PlanningWeek
import erp.planning.domain.Capacity
import erp.planning.domain.KitPart
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEntry
import erp.planning.domain.PartEvent
import erp.planning.domain.capacity
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.MaterialBalances
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

interface PieceMovements {
    /** O movimento com [id] (repetição) e todos os da peça [part]: o que o [erp.planning.domain.PartLedger] confere. */
    fun forMove(plant: PlantId, id: UUID, part: UUID): List<PartEvent>

    /** Histórico do mais novo para o mais antigo, só das peças em [parts] quando informadas. */
    fun page(plant: PlantId, parts: Set<UUID>?, cursor: String?): Page<PartEntry>

    /** O saldo manual de cada peça; com [parts], só delas. */
    fun totals(plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>

    fun insert(plant: PlantId, event: PartEvent, actor: Actor)
}

private val WEEK = Duration.ofHours(168)

/** Saldos de peças, capacidade de montagem e consumo semanal de materiais. */
@Service
class PartPlanning(
    private val sheets: ProductionCatalog,
    private val orders: ProductionOrders,
    private val assembly: AssemblyStock,
    private val materials: MaterialBalances,
    private val movements: PieceMovements,
    private val clock: Clock,
) : PlanningQueries {
    override fun week(group: GroupId, plant: PlantId): PlanningWeek = week(group, plant, Instant.now(clock))

    /** Consumo real no intervalo (at - 168 h, at]. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun week(group: GroupId, plant: PlantId, at: Instant): PlanningWeek {
        val usage = materials.between(group, plant, at.minus(WEEK), at)
        return PlanningWeek(at, usage.rows, usage.firstConsumptionAt?.plus(WEEK))
    }

    /** O saldo de cada peça ([PartBalance.of]); com [parts], só o delas, com os movimentos e as separações lidos só delas. */
    fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance> {
        val completed = orders.completedParts(group, plant).filterKeys { parts?.contains(it) ?: true }
        val manual = movements.totals(plant, parts)
        val separations = assembly.effects(plant, parts)
        return (completed.keys + manual.keys + separations.keys).associateWith { part ->
            PartBalance.of(completed[part], manual[part], separations[part]?.used, separations[part]?.reserved)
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

    private fun ProductionSheet.parts() = pieces.map { KitPart(checkNotNull(it.partId), it.name, it.perKit) }
}
