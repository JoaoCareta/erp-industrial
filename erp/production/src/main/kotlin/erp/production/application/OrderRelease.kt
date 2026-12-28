package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.production.api.OrderMaterial
import erp.production.api.OrderView
import erp.production.domain.MaterialNeed
import erp.production.domain.PartNeeds
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.ReservationLine
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Liberação da OS, com as peças do estoque e a reserva dos materiais. */
@Service
class OrderRelease(
    private val orders: OrderRepository,
    private val reservations: StockReservations,
    private val reports: StageReports,
    private val stockParts: OrderStockParts,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS precede o das peças e o dos materiais. A OS recebe antes o livre do estoque de peças
     * ([OrderStockParts.atRelease], Decisão 7) e reserva o material já líquido ([PartNeeds.reservation]); a caixa dos kits
     * que as prontas completam sai depois. A reserva e a liberação confirmam ou revertem juntas. Sem material bastante, a
     * reserva recusa dizendo o que falta; com [withShortage] ("Liberar mesmo assim", composição, 5.5a), ela reserva o
     * disponível de cada material e a OS grava a falta, na mesma transação.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun release(group: GroupId, plant: PlantId, id: UUID, actor: Actor, withShortage: Boolean = false): OrderView {
        val order = orders.required(plant, id, lock = true)
        // A repetição mostra a falta que resta, com a conta da consulta ([OrderService.views]): a OS pode ter reservado depois,
        // quando o material chegou (composição, 5.7), e a perda líquida soma ao necessário (Correção 1 da Fase 7).
        if (order.releasedAt != null) {
            val ids = listOf(id)
            return order.view(reservations.reserved(plant, ids)[id].orEmpty(), reports.adjusted(plant, ids)[id].orEmpty())
        }
        val received = stockParts.atRelease(group, plant, order, actor)
        val materials = PartNeeds.reservation(order, received)
        val lines = materials.filter { it.required > Quantity.ZERO }.map(::line)
        val spared = PartNeeds.spared(order, received).map(::line)
        val reserved = reservations.reserve(plant, id, lines, withShortage, spared).groupBy({ it.materialId }) { it.quantity }
            .mapValues { (_, quantities) -> quantities.reduce(Quantity::plus) }
        orders.markReleased(plant, id, actor, MaterialNeed.shortage(materials, reserved))
        stockParts.debitBox(group, plant, order, received, actor)
        audit.record(actor, AuditedOperation.ORDER_RELEASE, "$plant/$id", "OS ${order.number}")
        events.publishEvent(OrderReleased(plant, id))
        return orders.required(plant, id).view()
    }

    private fun line(material: OrderMaterial) =
        ReservationLine(material.materialId, material.unitId, material.required, material.name, material.unitCode)
}
