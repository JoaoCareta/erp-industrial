package erp.stock.application

import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.ItemPhoto
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockItemReference
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import erp.stock.api.Balance
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import erp.stock.api.MaterialStock
import erp.stock.api.OpeningCosts
import erp.stock.api.StockMaterial
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

enum class StockCategory(override val key: String) : Keyed {
    RAW("raw"),
    SUBPRODUCT("subproduct"),
    ;

    override fun toString() = key
}

/**
 * Material com a classificação do estoque. Um subproduto lista as fichas que o usam ([parents]);
 * uma matéria-prima lista também os intermediários que as fichas vigentes produzem a partir dela.
 */
data class InventoryMaterial(
    @get:JsonUnwrapped val material: StockMaterial,
    val category: StockCategory,
    val parents: List<StockItemReference>,
    val subproducts: List<StockItemReference>,
)

data class InventoryProduct(@get:JsonUnwrapped val balance: KitBalance, val subproducts: List<StockItemReference>)

/** Leituras do estoque que combinam saldos da fábrica com as fichas vigentes do grupo. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class StockInventoryService(
    private val stock: MaterialStock,
    private val finished: FinishedStock,
    private val accounts: FinishedAccounts,
    private val catalog: StockCatalog,
    private val openingCosts: OpeningCosts,
) {
    fun materials(group: GroupId, plant: PlantId): List<InventoryMaterial> {
        val intermediate = catalog.subproducts(group)
        val byInput = catalog.materialUses(group).groupBy { it.input.id }
        return stock.list(group, plant).map { material ->
            val uses = byInput[material.id].orEmpty()
            val parents = uses.map { it.parent }
            if (material.id in intermediate) {
                InventoryMaterial(material, StockCategory.SUBPRODUCT, parents, emptyList())
            } else {
                InventoryMaterial(
                    material,
                    StockCategory.RAW,
                    parents,
                    uses.mapNotNull {
                        it.output
                    }.distinctBy { it.id }.sortedBy { it.code },
                )
            }
        }
    }

    /**
     * Extrato do material; o autor de cada conferência só aparece para quem vê `stock.data.people`, e o custo do inventário
     * inicial para quem vê `stock.data.costs`.
     */
    fun balance(scope: RecordScope, plant: PlantId, material: UUID, cursor: String? = null): Balance {
        val balance = stock.balance(scope.group, plant, material, cursor)
        val costs = scope.shows(Permission.STOCK_COSTS)
        return balance.copy(
            movements = if (scope.shows(Permission.STOCK_PEOPLE)) {
                balance.movements
            } else {
                balance.movements.map {
                    it.copy(actorName = null)
                }
            },
            openingCost = if (costs) openingCost(plant, material) else null,
            showsCosts = costs,
        )
    }

    fun products(group: GroupId, plant: PlantId, product: UUID? = null): List<StockItemReference> =
        catalog.finishedProducts(group, accounts.products(plant, product), product)

    fun productBalance(group: GroupId, plant: PlantId, product: UUID): InventoryProduct {
        if (products(group, plant, product).isEmpty()) notFound("Produto ausente")
        val intermediate = catalog.subproducts(group)
        val used = catalog.materialUses(group, product).map { it.input }.filter { it.id in intermediate }
        return InventoryProduct(finished.balance(plant, product), used)
    }

    fun photo(group: GroupId, item: UUID): ItemPhoto = catalog.photo(group, item)

    private fun openingCost(plant: PlantId, material: UUID): String? =
        openingCosts.unitCosts(plant, setOf(material))[material]?.let { Money.of(it).toString() }
}
