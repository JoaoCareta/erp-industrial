package erp.stock

import com.fasterxml.jackson.annotation.JsonUnwrapped
import erp.engineering.StockCatalog
import erp.engineering.StockItemReference
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

enum class StockCategory { raw, subproduct }
data class InventoryMaterial(@get:JsonUnwrapped val material: StockMaterial, val category: StockCategory,
                             val parents: List<StockItemReference>, val subproducts: List<StockItemReference>)
data class InventoryProduct(@get:JsonUnwrapped val balance: KitBalance, val subproducts: List<StockItemReference>)

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class StockInventory(private val stock: Stock, private val finished: FinishedStock,
                     private val catalog: StockCatalog, private val db: JdbcTemplate) {
    fun materials(group: String, plant: String): List<InventoryMaterial> {
        val intermediate = catalog.subproducts(group)
        val byInput = catalog.materialUses(group).groupBy { it.input.id }
        return stock.list(group, plant).map { material ->
            val uses = byInput[material.id].orEmpty()
            val parents = uses.map { it.parent }
            if (material.id in intermediate)
                InventoryMaterial(material, StockCategory.subproduct, parents, emptyList())
            else InventoryMaterial(material, StockCategory.raw, parents,
                uses.mapNotNull { it.output }.distinctBy { it.id }.sortedBy { it.code })
        }
    }

    fun products(group: String, plant: String, product: UUID? = null): List<StockItemReference> {
        val accounts = db.queryForList(
            "select product_id from finished_stock where plant_id=? and (? is null or product_id=?)",
            UUID::class.java, plant, product, product
        ).filterNotNull().toSet()
        return catalog.finishedProducts(group, accounts, product)
    }

    fun productBalance(group: String, plant: String, product: UUID): InventoryProduct {
        if (products(group, plant, product).isEmpty()) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Produto ausente")
        val intermediate = catalog.subproducts(group)
        val used = catalog.materialUses(group, product).map { it.input }.filter { it.id in intermediate }
        return InventoryProduct(finished.balance(plant, product), used)
    }
}
