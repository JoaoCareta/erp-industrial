package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.OrderClosed
import erp.production.api.OrderCreated
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderReleased
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.production.domain.MaterialNeed
import erp.production.domain.ProductionOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
import erp.stock.api.ReservationLine
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Ciclo de vida da OS: criação a partir da ficha publicada, liberação com reserva de materiais e encerramento. */
@Service
class OrderService(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val catalog: ProductionCatalog,
    private val reservations: StockReservations,
    private val assembly: AssemblyStock,
    private val costs: InternalCostGate,
    private val external: ExternalKitBacklog,
    private val events: ApplicationEventPublisher,
) : ProductionOrders {
    fun aggregate(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder =
        orders.find(plant, id, lock) ?: notFound("OS ausente nesta unidade")

    override fun list(plant: PlantId): List<OrderView> = orders.list(plant).map { it.view() }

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

    /** A chave de criação é o UUID escolhido pelo cliente. A OS fixa materiais e roteiro antes da liberação. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(group: GroupId, plant: PlantId, id: UUID, productId: UUID, version: Int, quantity: Int, actor: Actor): OrderView {
        val sheet = catalog.sheet(group, productId, version)
        val materials = ProductionOrder.materials(
            sheet.materials.map {
                MaterialNeed(it.materialId, it.name, it.unitId, it.unitCode, Quantity.of(it.perKit))
            },
            quantity,
        )
        val pieces = sheet.pieces.map { OrderPiece(it.name, it.perKit, it.steps, it.partId) }
        val output = sheet.output?.let { OrderOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }
        val created = orders.find(plant, id, lock = false) == null
        orders.insertIfAbsent(
            NewOrder(
                plant, id, productId, version, quantity, sheet.product.code, sheet.product.name, materials, pieces,
                output, actor,
            ),
        )
        val order = aggregate(plant, id)
        order.requireCreatedWith(productId, version, quantity)
        if (created) events.publishEvent(OrderCreated(plant, id))
        return order.view()
    }

    /** O bloqueio da OS precede os dos materiais. A reserva e a liberação confirmam ou revertem juntas. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun release(plant: PlantId, id: UUID, actor: Actor): OrderView {
        val order = aggregate(plant, id, lock = true)
        if (order.releasedAt != null) return order.view()
        events.publishEvent(OrderReleased(plant, id))
        reservations.reserve(plant, id, order.materials.map { ReservationLine(it.materialId, it.unitId, it.required.toBigDecimal()) })
        orders.markReleased(plant, id, actor)
        return get(plant, id)
    }

    /** Encerra a OS devolvendo a reserva restante e cancelando separações abertas. Intermediários registram o custo final. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun close(plant: PlantId, id: UUID, actor: Actor, reason: Reason, totalCost: String?): OrderView {
        val order = aggregate(plant, id, lock = true)
        if (order.producesIntermediate) costs.finalize(plant, id, totalCost)
        if (!order.close(reason.text, totalCost, external.outstandingKits(plant, id))) return order.view()
        events.publishEvent(OrderClosed(plant, id))
        reservations.releaseRemaining(plant, id, order.materials.map { it.materialId })
        assembly.close(plant, id)
        orders.markClosed(plant, id, actor, reason.text)
        return get(plant, id)
    }
}
