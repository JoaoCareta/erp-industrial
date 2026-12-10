package erp.purchasing.application

import erp.engineering.api.StockCatalog
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensure
import erp.stock.api.MaterialStock
import erp.stock.api.StockMaterial
import org.springframework.stereotype.Service
import java.util.UUID

const val SUBPRODUCT_PURCHASE = "Compras registra só matéria-prima: o subproduto entra no estoque pela OS de subproduto"

/**
 * Compras registra só matéria-prima. O subproduto, o mesmo que o Estoque separa da matéria-prima, continua na lista (o histórico
 * nomeia as compras antigas dele), mas sem aceitar compra.
 */
@Service
class PurchasableMaterials(private val stock: MaterialStock, private val catalog: StockCatalog) {
    fun list(group: GroupId, plant: PlantId): List<StockMaterial> {
        val subproducts = catalog.subproducts(group)
        return stock.list(group, plant).map { it.copy(canReceive = it.canReceive && it.id !in subproducts) }
    }

    fun requireRaw(group: GroupId, material: UUID) = ensure(material !in catalog.subproducts(group)) { SUBPRODUCT_PURCHASE }
}
