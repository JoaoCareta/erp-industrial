package erp.production.application

import erp.production.api.AssembledParts
import erp.production.api.OrderView
import erp.production.api.PartAssemblies
import erp.production.api.ProductionOrders
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.UUID

/** As peças montadas nas OS de produto, para a tendência da quinzena do Planejamento. */
@Service
class AssemblyHistoryQuery(private val receipts: KitReceiptRepository, private val orders: ProductionOrders) : PartAssemblies {
    override fun between(plant: PlantId, start: Instant, end: Instant): List<AssembledParts> {
        val received = receipts.between(plant, start, end)
        return assembled(received, orders.views(plant, received.mapTo(HashSet()) { it.orderId }))
    }
}

/** Cada conferência monta as peças da OS dela: unidades conferidas × peças por kit; a peça sem cadastro não entra. */
internal fun assembled(received: List<ReceivedAt>, views: Map<UUID, OrderView>): List<AssembledParts> = received.flatMap { receipt ->
    views[receipt.orderId]?.pieces.orEmpty().mapNotNull { piece ->
        piece.partId?.let { AssembledParts(it, receipt.at, receipt.quantity.toLong() * piece.perKit) }
    }
}
