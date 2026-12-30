package erp.planning.application

import erp.access.api.PlantDirectory
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockCatalog
import erp.planning.api.FortnightView
import erp.planning.api.PlanningFortnight
import erp.planning.api.SalesHistory
import erp.planning.domain.FortnightInput
import erp.planning.domain.Window
import erp.planning.domain.fortnight
import erp.planning.domain.inProduction
import erp.production.api.PartAssemblies
import erp.production.api.ProductionOrders
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AvailableMaterials
import erp.stock.api.FinishedStock
import erp.stock.api.InternalProductionStock
import erp.stock.api.MaterialStock
import erp.stock.api.StockMaterial
import erp.stock.api.planning.ItemUse
import erp.stock.api.planning.MaterialBalances
import erp.stock.api.planning.PartStock
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A tendência e a sugestão da quinzena: lê as vendas, as saídas, as fichas e os saldos e entrega a conta ao domínio. */
@Service
class FortnightQuery(
    private val directory: PlantDirectory,
    private val clock: Clock,
    private val sales: SalesHistory,
    private val materials: MaterialBalances,
    private val assemblies: PartAssemblies,
    private val catalog: FortnightCatalog,
    private val balances: FortnightBalances,
) : PlanningFortnight {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun fortnight(group: GroupId, plant: PlantId): FortnightView {
        val now = Instant.now(clock)
        val zone = directory.timeZone(plant)
        val window = Window(LocalDate.ofInstant(now, zone))
        val start = window.start(zone)
        val end = window.expiresAt(zone)
        val sheets = catalog.sheets(group)
        val parts = sheets.flatMap { sheet -> sheet.pieces.mapNotNull { it.partId } }.toSet()
        val intermediateProducts = catalog.intermediateProducts(group)
        val stocked = catalog.materials(group, plant)
        val finished = sheets.flatMap { sheet -> sheet.bundleLines.map { it.productId } + sheet.product.productId }.toSet()
        val uses = materials.uses(plant, start, end) +
            assemblies.between(plant, start, end).map { ItemUse(it.partId, it.at, Quantity.of(BigDecimal.valueOf(it.quantity))) }
        val input = FortnightInput(
            window,
            zone,
            sales.sold(plant, window.first, window.today),
            uses,
            sheets,
            catalog.compositions(group, parts + intermediateProducts),
            stocked,
            intermediateProducts,
            balances.free(group, plant, stocked.map { it.id }, parts, finished),
            balances.inProduction(plant),
        )
        return fortnight(input, now)
    }
}

/** As fichas da análise: a última versão publicada de cada produto e kit (sem a de produto intermediário) e a de cada peça e produto intermediário. */
@Component
class FortnightCatalog(
    private val sheets: ProductionCatalog,
    private val compositions: CompositionCatalog,
    private val stock: StockCatalog,
    private val materials: MaterialStock,
) {
    fun sheets(group: GroupId): List<ProductionSheet> {
        val latest = sheets.products(group).filter { it.outputUnitCode == null }.groupBy { it.productId }
            .map { (product, versions) -> SheetVersion(product, versions.maxOf { it.version }) }
        return sheets.sheets(group, latest.toSet())
    }

    fun compositions(group: GroupId, items: Set<UUID>) = compositions.compositions(group, items)

    fun intermediateProducts(group: GroupId): Set<UUID> = stock.intermediateProducts(group)

    fun materials(group: GroupId, plant: PlantId): List<StockMaterial> = materials.list(group, plant)
}

/** O livre de cada item (material, peça e acabado) e o que as OS liberadas ainda vão entregar. */
@Component
class FortnightBalances(
    private val available: AvailableMaterials,
    private val parts: PartStock,
    private val finished: FinishedStock,
    private val orders: ProductionOrders,
    private val internal: InternalProductionStock,
) {
    fun free(group: GroupId, plant: PlantId, materials: Collection<UUID>, partIds: Set<UUID>, products: Set<UUID>): Map<UUID, Quantity> =
        available.available(plant, materials) +
            parts.balances(group, plant, partIds).mapValues { whole(it.value.free) } +
            finished.balances(plant, products).mapValues { whole(it.value.available) }

    fun inProduction(plant: PlantId): Map<UUID, Quantity> {
        val released = orders.released(plant)
        val (intermediate, kits) = released.partition { it.output != null }
        return inProduction(released, orders.receivedKits(plant, kits.map { it.id }), internal.settled(plant, intermediate.map { it.id }))
    }

    private fun whole(units: Long) = Quantity.of(BigDecimal.valueOf(units))
}
