package erp.production.application

import erp.production.api.AssembledParts
import erp.production.api.PartAssemblies
import erp.production.api.ProductionOrders
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import java.time.Instant

/** As peças montadas nas OS de produto, para a tendência da quinzena do Planejamento. */
@Service
class AssemblyHistoryQuery(private val receipts: KitReceiptRepository, private val orders: ProductionOrders) : PartAssemblies {
    override fun between(plant: PlantId, start: Instant, end: Instant): List<AssembledParts> {
        val received = receipts.between(plant, start, end)
        val views = orders.views(plant, received.mapTo(HashSet()) { it.orderId })
        return received.flatMap { receipt ->
            views[receipt.orderId]?.pieces.orEmpty().mapNotNull { piece ->
                piece.partId?.let { AssembledParts(it, receipt.at, receipt.quantity.toLong() * piece.perKit) }
            }
        }
    }
}
