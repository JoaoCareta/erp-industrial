package erp.purchasing.application

import erp.engineering.api.StockCatalog
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.MaterialStock
import erp.stock.api.StockMaterial
import org.springframework.stereotype.Service

/**
 * Compras registra só matéria-prima. O produto intermediário, o mesmo que o Estoque separa da matéria-prima, continua na lista (o histórico
 * nomeia as compras antigas dele), mas sem aceitar compra.
 */
@Service
class PurchasableMaterials(private val stock: MaterialStock, private val catalog: StockCatalog) {
    fun list(group: GroupId, plant: PlantId): List<StockMaterial> {
        val intermediateProducts = catalog.intermediateProducts(group)
        return stock.list(group, plant).map { it.copy(canReceive = it.canReceive && it.id !in intermediateProducts) }
    }

    fun requireRaw(group: GroupId, order: PurchaseOrder) = order.requireRaw(catalog.intermediateProducts(group))
}
