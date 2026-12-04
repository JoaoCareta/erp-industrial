package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.engineering.api.ProductionCatalog
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.OrderClosed
import erp.production.api.OrderCreated
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderReleased
import erp.production.api.OrderView
import erp.production.domain.MaterialNeed
import erp.production.domain.ProductionOrder
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.forbidden
import erp.stock.api.AssemblyStock
import erp.stock.api.ReservationLine
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Ciclo de vida da OS: criação a partir da ficha publicada, liberação com reserva de materiais e encerramento. */
@Service
class OrderLifecycle(
    private val orders: OrderRepository,
    private val catalog: ProductionCatalog,
    private val reservations: StockReservations,
    private val assembly: AssemblyStock,
    private val costs: InternalCostGate,
    private val external: ExternalKitBacklog,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
    private val plants: PlantLock,
) {
    /**
     * A chave de criação é o UUID escolhido pelo cliente. A OS fixa materiais e roteiro antes da liberação. O bloqueio
     * da fábrica (o mesmo da numeração) vem antes de procurar a OS: duas criações iguais publicam `OrderCreated` uma vez.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(group: GroupId, plant: PlantId, id: UUID, productId: UUID, version: Int, quantity: Int, actor: Actor): OrderView {
        plants.lock(plant)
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
        val order = orders.required(plant, id)
        order.requireCreatedWith(productId, version, quantity)
        if (created) events.publishEvent(OrderCreated(plant, id))
        return order.view()
    }

    /** O bloqueio da OS precede os dos materiais. A reserva e a liberação confirmam ou revertem juntas. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun release(plant: PlantId, id: UUID, actor: Actor): OrderView {
        val order = orders.required(plant, id, lock = true)
        if (order.releasedAt != null) return order.view()
        reservations.reserve(plant, id, order.materials.map { ReservationLine(it.materialId, it.unitId, it.required.toBigDecimal()) })
        orders.markReleased(plant, id, actor)
        audit.record(actor, AuditedOperation.ORDER_RELEASE, "$plant/$id", "OS ${order.number}")
        events.publishEvent(OrderReleased(plant, id))
        return orders.required(plant, id).view()
    }

    /** Encerra a OS devolvendo a reserva restante e cancelando separações abertas. Intermediários registram o custo final. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun close(plant: PlantId, id: UUID, actor: Actor, reason: Reason, totalCost: String?, reading: RecordScope): OrderView {
        val order = orders.required(plant, id, lock = true)
        if (order.producesIntermediate) {
            if (!reading.allowsField(Permission.ORDERS_COSTS)) forbidden()
            costs.finalize(plant, id, totalCost)
        }
        if (!order.close(reason.text, totalCost, external.outstandingKits(plant, id))) return order.view()
        reservations.releaseRemaining(plant, id, order.materials.map { it.materialId })
        assembly.close(plant, id)
        orders.markClosed(plant, id, actor, reason.text)
        audit.record(actor, AuditedOperation.ORDER_CLOSE, "$plant/$id", "OS ${order.number}: ${reason.text}")
        events.publishEvent(OrderClosed(plant, id))
        return orders.required(plant, id).view()
    }
}
