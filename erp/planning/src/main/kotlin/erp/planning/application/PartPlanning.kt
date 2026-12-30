package erp.planning.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.SheetVersion
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningQueries
import erp.planning.domain.Capacity
import erp.planning.domain.PlannedProduct
import erp.planning.domain.capacity
import erp.planning.domain.finishedBalances
import erp.planning.domain.kitLines
import erp.planning.domain.plannedProducts
import erp.production.api.ProductionOrders
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.FinishedStock
import erp.stock.api.planning.PartStock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Capacidade de montagem com o saldo de peças do Estoque. */
@Service
class PartPlanning(
    private val sheets: ProductionCatalog,
    private val partStock: PartStock,
    private val orders: ProductionOrders,
    private val finished: FinishedStock,
) : PlanningQueries {
    /** As fichas publicadas que montam kits (composição, 6.1: a do produto intermediário fica de fora) e as excluídas ainda em OS liberada. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun products(group: GroupId, plant: PlantId): List<PlannedProduct> {
        val inUse = orders.released(plant).mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
        return plannedProducts(sheets.products(group), inUse) { sheets.sheets(group, it) }
    }

    /** Na ficha do kit de produtos (ADR 0028), a capacidade vem do disponível de acabados de cada produto. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun capacity(group: GroupId, plant: PlantId, product: UUID, version: Int): Capacity {
        val sheet = sheets.sheet(group, product, version)
        return capacity(sheet.kitLines(), balances(group, plant, listOf(sheet))).copy(bundle = sheet.bundleLines.isNotEmpty())
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun assembly(group: GroupId, plant: PlantId): List<AssemblyOption> {
        val kits = sheets.kitSheets(group)
        val balances = balances(group, plant, kits)
        return kits.map { sheet ->
            val capacity = capacity(sheet.kitLines(), balances)
            AssemblyOption(
                sheet.product.productId,
                sheet.product.name,
                sheet.product.version,
                capacity.kits,
                capacity.parts.filter { it.kits == capacity.kits }.map { it.name },
            )
        }.sortedWith(compareBy({ it.productName }, { it.productId }, { -it.version }))
    }

    /** O saldo das peças e, quando alguma das [kits] é de kit de produtos, o de acabados dos produtos dela, numa leitura. */
    private fun balances(group: GroupId, plant: PlantId, kits: List<ProductionSheet>) = partStock.balances(group, plant) +
        kits.flatMap { sheet -> sheet.bundleLines.map { it.productId } }.toSet()
            .let { products -> if (products.isEmpty()) emptyMap() else finishedBalances(finished.balances(plant, products)) }
}
