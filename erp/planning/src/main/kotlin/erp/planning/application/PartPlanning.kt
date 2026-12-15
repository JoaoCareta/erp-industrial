package erp.planning.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.SheetVersion
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningQueries
import erp.planning.api.PlanningWeek
import erp.planning.domain.Capacity
import erp.planning.domain.PlannedProduct
import erp.planning.domain.capacity
import erp.planning.domain.kitParts
import erp.planning.domain.plannedProducts
import erp.production.api.ProductionOrders
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.MaterialBalances
import erp.stock.api.PartStock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

private val WEEK = Duration.ofHours(168)

/** Capacidade de montagem com o saldo de peças do Estoque e consumo semanal de materiais. */
@Service
class PartPlanning(
    private val sheets: ProductionCatalog,
    private val partStock: PartStock,
    private val materials: MaterialBalances,
    private val clock: Clock,
    private val orders: ProductionOrders,
) : PlanningQueries {
    override fun week(group: GroupId, plant: PlantId): PlanningWeek = week(group, plant, Instant.now(clock))

    /** Consumo real no intervalo (at - 168 h, at]. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun week(group: GroupId, plant: PlantId, at: Instant): PlanningWeek {
        val usage = materials.between(group, plant, at.minus(WEEK), at)
        return PlanningWeek(at, usage.rows, usage.firstConsumptionAt?.plus(WEEK))
    }

    /** As fichas publicadas que montam kits (composição, 6.1: a do subproduto fica de fora) e as excluídas ainda em OS liberada. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun products(group: GroupId, plant: PlantId): List<PlannedProduct> {
        val inUse = orders.released(plant).mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
        return plannedProducts(sheets.products(group), inUse) { sheets.sheets(group, it) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun capacity(group: GroupId, plant: PlantId, product: UUID, version: Int): Capacity =
        capacity(sheets.sheet(group, product, version).parts(), partStock.balances(group, plant))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun assembly(group: GroupId, plant: PlantId): List<AssemblyOption> {
        val balances = partStock.balances(group, plant)
        return sheets.kitSheets(group).map { sheet ->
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

    private fun ProductionSheet.parts() = kitParts(pieces)
}
