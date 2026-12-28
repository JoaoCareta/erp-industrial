package erp.stock.application

import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.ItemPhoto
import erp.engineering.api.SheetKind
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockItemReference
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import erp.stock.api.Balance
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import erp.stock.api.MaterialStock
import erp.stock.api.PricesInUse
import erp.stock.api.PurchaseOrigins
import erp.stock.api.StockMaterial
import erp.stock.domain.MaterialTotals
import erp.stock.domain.StockValue
import erp.stock.domain.purchasedEntries
import erp.stock.domain.requireManualEntry
import erp.stock.domain.withPurchases
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

enum class StockCategory(override val key: String) : Keyed {
    RAW("raw"),
    INTERMEDIATE_PRODUCT("intermediateProduct"),
    ;

    override fun toString() = key
}

/** Uma ficha vigente que usa o material: a do produto intermediário, a da peça ou a do produto (composição, 4.9). */
data class UsedIn(@get:JsonUnwrapped val item: StockItemReference, val kind: SheetKind)

/**
 * Material com a classificação do estoque, as fichas vigentes que o usam ([usedIn]), na ordem produto intermediário, peça, produto, e o saldo
 * de hoje na fábrica ([totals]).
 */
data class InventoryMaterial(
    @get:JsonUnwrapped val material: StockMaterial,
    val category: StockCategory,
    val usedIn: List<UsedIn>,
    @get:JsonUnwrapped val totals: MaterialTotals,
)

/** Produto da lista do estoque com o saldo dele na fábrica, o mesmo de [InventoryProduct]. */
data class ListedProduct(@get:JsonUnwrapped val item: StockItemReference, @get:JsonUnwrapped val balance: KitBalance)

data class InventoryProduct(@get:JsonUnwrapped val balance: KitBalance, val intermediateProducts: List<StockItemReference>)

/** Leituras do estoque que combinam saldos da fábrica com as fichas vigentes do grupo. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class StockInventoryService(
    private val stock: MaterialStock,
    private val finished: FinishedStock,
    private val accounts: FinishedAccounts,
    private val catalog: StockCatalog,
    private val prices: PricesInUse,
    private val origins: PurchaseOrigins,
    private val windows: MaterialWindows,
) {
    fun materials(group: GroupId, plant: PlantId): List<InventoryMaterial> {
        val intermediate = catalog.intermediateProducts(group)
        val byInput = catalog.materialUses(group).groupBy({ it.input.id }) { UsedIn(it.parent, it.sheet) }
        val totals = windows.current(plant)
        return stock.list(group, plant).map { material ->
            val category = if (material.id in intermediate) StockCategory.INTERMEDIATE_PRODUCT else StockCategory.RAW
            InventoryMaterial(material, category, byInput[material.id].orEmpty(), totals[material.id] ?: MaterialTotals.UNMOVED)
        }
    }

    /**
     * Extrato do material; quem lançou cada movimento só aparece para quem vê `stock.data.people`, e o preço em uso de
     * Compras e o preço total do físico ([StockValue]) para quem vê `stock.data.costs`. A entrada que veio de compra diz a
     * compra (Dia na fábrica, A1-23), e o estorno dela também (R1-04).
     */
    fun balance(scope: RecordScope, plant: PlantId, material: UUID, cursor: String? = null): Balance {
        val balance = stock.balance(scope.group, plant, material, cursor)
        val costs = scope.shows(Permission.STOCK_COSTS)
        val price = if (costs) prices.inUse(scope.group, plant, material) else null
        val people = scope.shows(Permission.STOCK_PEOPLE)
        val receipts = purchasedEntries(balance.movements)
        val bought = if (receipts.isEmpty()) emptyMap() else origins.of(plant, receipts)
        return balance.copy(
            movements = balance.movements.withPurchases(bought).map { it.copy(actorName = it.actorName.takeIf { people }) },
            priceInUse = price,
            stockValue = StockValue.of(balance.physical, price),
            showsCosts = costs,
        )
    }

    fun products(group: GroupId, plant: PlantId): List<ListedProduct> {
        val listed = references(group, plant)
        val balances = finished.balances(plant, listed.map { it.id })
        return listed.map { ListedProduct(it, balances.getValue(it.id)) }
    }

    private fun references(group: GroupId, plant: PlantId, product: UUID? = null): List<StockItemReference> =
        catalog.finishedProducts(group, accounts.products(plant, product), product)

    fun productBalance(group: GroupId, plant: PlantId, product: UUID): InventoryProduct {
        if (references(group, plant, product).isEmpty()) notFound("Produto ausente")
        val intermediate = catalog.intermediateProducts(group)
        val used = catalog.materialUses(group, product).map { it.input }.filter { it.id in intermediate }
        return InventoryProduct(finished.balance(plant, product), used)
    }

    fun photo(group: GroupId, item: UUID): ItemPhoto = catalog.photo(group, item)

    /** O estorno pelo Estoque recusa a entrada que veio de compra; a ligação da compra ao movimento nunca muda. */
    fun requireStockEntry(plant: PlantId, source: UUID) = requireManualEntry(origins.of(plant, listOf(source)).isNotEmpty())
}
