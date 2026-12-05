package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.production.domain.ProductionOrder
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Leitura e bloqueio das OS, também para os outros módulos. Criar, liberar e encerrar ficam em [OrderLifecycle]. */
@Service
class OrderService(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val catalog: ProductionCatalog,
) : ProductionOrders {
    fun aggregate(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder = orders.required(plant, id, lock)

    override fun released(plant: PlantId): List<OrderView> = orders.released(plant).map { it.view() }

    override fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long> = orders.numbers(plant, ids)

    fun page(plant: PlantId, before: Long?, limit: Int): List<OrderView> = orders.page(plant, before, limit).map { it.view() }

    override fun get(plant: PlantId, id: UUID): OrderView = aggregate(plant, id).view()

    /** Comandos operacionais bloqueiam a OS antes dos materiais e do produto acabado. */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lock(plant: PlantId, id: UUID): OrderView = aggregate(plant, id, lock = true).view()

    override fun receivedKits(plant: PlantId, order: UUID): Int = receipts.received(plant, order)

    /** Uma peça de montagem entra na última etapa. A OS de intermediário abastece exclusivamente o material na conferência. */
    override fun completedParts(group: GroupId, plant: PlantId): Map<UUID, Long> {
        val progress = reports.assemblyProgress(plant).groupBy { it.order }
        val legacy by lazy { catalog.sheets(group).associateBy { it.product.productId to it.product.version } }
        val totals = mutableMapOf<UUID, Long>()
        for (order in orders.assemblyOrders(plant)) {
            for (line in progress[order.id].orEmpty()) {
                if (line.step != order.pieces[line.piece].steps.lastIndex) continue
                val part = order.partOf(line.piece) { legacy.getValue(order.productId to order.version).pieces.map { it.partId } }
                totals.merge(part, line.amount, Long::plus)
            }
        }
        return totals
    }
}
