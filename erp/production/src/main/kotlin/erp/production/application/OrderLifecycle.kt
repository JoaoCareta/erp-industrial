package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.engineering.api.ProductionCatalog
import erp.production.api.Consumption
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.MaterialCosts
import erp.production.api.OrderClosed
import erp.production.api.OrderCreated
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderReleased
import erp.production.api.OrderView
import erp.production.api.PieceInput
import erp.production.domain.ClosureMaterials
import erp.production.domain.MaterialNeed
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.stock.api.AssemblyStock
import erp.stock.api.ReservationLine
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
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
    private val reports: StageReports,
    private val materialCosts: MaterialCosts,
    private val clock: Clock,
    private val stockParts: OrderStockParts,
) {
    /**
     * A chave de criação é o UUID escolhido pelo cliente. A OS fixa materiais e roteiro antes da liberação. O bloqueio
     * da fábrica (o mesmo da numeração) vem antes de procurar a OS: duas criações iguais publicam `OrderCreated` uma vez.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(group: GroupId, plant: PlantId, id: UUID, productId: UUID, version: Int, quantity: Int, actor: Actor): OrderView {
        plants.lock(plant)
        val sheet = catalog.sheet(group, productId, version)
        val materials = sheet.orderMaterials(quantity)
        val pieces = sheet.pieces.map { piece ->
            val inputs = piece.inputs.map { PieceInput(it.materialId, it.step, it.perPiece, it.piecesPerPlate, it.platesPerCut) }
            OrderPiece(piece.name, piece.perKit, piece.steps, piece.partId, inputs)
        }
        val output = sheet.output?.let { OrderOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }
        val created = orders.find(plant, id, lock = false) == null
        orders.insertIfAbsent(
            NewOrder(
                plant, id, productId, version, quantity, sheet.product.code, sheet.product.name, materials, pieces,
                output, actor, sheet.productSteps,
            ),
        )
        val order = orders.required(plant, id)
        order.requireCreatedWith(productId, version, quantity)
        if (created) events.publishEvent(OrderCreated(plant, id))
        return order.view()
    }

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
        stockParts.debitBox(group, plant, order, emptyList(), received, actor)
        audit.record(actor, AuditedOperation.ORDER_RELEASE, "$plant/$id", "OS ${order.number}")
        events.publishEvent(OrderReleased(plant, id))
        return orders.required(plant, id).view()
    }

    /**
     * Encerra a OS: devolve ao estoque as peças do estoque que sobraram ([OrderStockParts.giveBack]), baixa a perda de cada
     * material conferido ([losses], Economia) com o custo médio do momento, grava as perdas, devolve a reserva restante (a
     * sobra) e cancela separações abertas. Intermediários registram o custo final. A repetição
     * (o mesmo motivo) não baixa de novo.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun close(
        plant: PlantId,
        id: UUID,
        actor: Actor,
        reason: Reason,
        totalCost: String?,
        reading: RecordScope,
        losses: List<Consumption> = emptyList(),
    ): OrderView {
        val order = orders.required(plant, id, lock = true)
        val finalCost = order.finalCost(reading, totalCost)
        if (finalCost != null) costs.finalize(plant, id, finalCost)
        if (!order.close(reason.text, totalCost, external.outstandingKits(plant, id))) return order.view()
        stockParts.giveBack(reading.group, plant, order, actor)
        writeOff(reading.group, plant, order, ClosureMaterials.of(order, losses), actor)
        reservations.releaseRemaining(plant, id, order.materials.map { it.materialId })
        assembly.close(plant, id)
        orders.markClosed(plant, id, actor, reason.text)
        audit.record(actor, AuditedOperation.ORDER_CLOSE, "$plant/$id", "OS ${order.number}: ${reason.text}")
        events.publishEvent(OrderClosed(plant, id))
        return orders.required(plant, id).view()
    }

    /**
     * A perda sai do estoque com o id da OS como chave do apontamento e é gravada com o custo médio daquele momento; sem perda,
     * nada muda.
     */
    private fun writeOff(group: GroupId, plant: PlantId, order: ProductionOrder, lost: List<ReportMaterial>, actor: Actor) {
        if (lost.isEmpty()) return
        val prices = materialCosts.average(group, plant, lost.map { it.materialId }.toSet())
        val lines = lost.map { it.copy(unitCost = prices[it.materialId]) }
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.consume(group, plant, order.id, order.id, ReportMaterials.debit(order, lines), actor, occurredAt)
        orders.insertClosure(plant, order.id, lines)
    }

    private fun line(material: OrderMaterial) =
        ReservationLine(material.materialId, material.unitId, material.required, material.name, material.unitCode)
}
