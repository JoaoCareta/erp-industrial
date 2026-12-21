package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.engineering.api.ProductionCatalog
import erp.production.api.Consumption
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.MaterialCosts
import erp.production.api.OrderMaterial
import erp.production.api.OrderView
import erp.production.api.StageHourlyRates
import erp.production.domain.ClosureCost
import erp.production.domain.ClosureEstimate
import erp.production.domain.ClosureMaterials
import erp.production.domain.MaterialNeed
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.production.domain.SeparatedKits
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.forbidden
import erp.shared.kernel.notFound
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
    private val rates: StageHourlyRates,
    private val lots: OrderService,
    private val starts: StageStarts,
) {
    /**
     * A chave de criação é o UUID escolhido pelo cliente. A OS fixa materiais e roteiro antes da liberação. O bloqueio
     * da fábrica (o mesmo da numeração) vem antes de procurar a OS: duas criações iguais publicam `OrderCreated` uma vez. Só a
     * OS nova recusa a versão excluída ([ProductionCatalog.lockSheet]); a repetição devolve a que já existe.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun create(group: GroupId, plant: PlantId, id: UUID, productId: UUID, version: Int, quantity: Int, actor: Actor): OrderView {
        plants.lock(plant)
        val created = orders.find(plant, id, lock = false) == null
        val sheet = if (created) catalog.lockSheet(group, productId, version) else catalog.sheet(group, productId, version)
        orders.insertIfAbsent(
            NewOrder(
                plant, id, productId, version, quantity, sheet.product.code, sheet.product.name, sheet.orderMaterials(quantity),
                sheet.orderPieces(), sheet.orderOutput(), actor, sheet.productSteps, sheet.orderBundleLines(),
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
     * Encerra a OS, recusada com kits ou peças ainda com terceiros (R1-07): devolve ao estoque as peças do estoque que
     * sobraram e lança a sobra do lote ([OrderStockParts.giveBack], A2-26 (2)), baixa a perda de cada material conferido ([losses], Economia) com o custo médio do momento, grava as perdas,
     * devolve a reserva restante (a sobra) e cancela separações abertas. Intermediários registram o custo final: o informado
     * ou, sem ele, o que o ERP calcula com a perda do encerramento e o serviço dos terceiros ([ClosureCost], dia na fábrica,
     * A2-23 e R1-07). Os inícios abertos da OS somem, sem fato: ninguém mais aponta nela. A repetição (o mesmo motivo) não baixa
     * de novo.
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
        val order = external.routed(plant, orders.required(plant, id, lock = true))
        val typed = order.finalCost(reading, totalCost)
        val lost = priced(reading.group, plant, ClosureMaterials.of(order, losses))
        finalCost(plant, order, typed, lost)?.let { costs.finalize(plant, id, it) }
        if (!order.close(reason.text, totalCost, external.outstandingKits(plant, id))) return order.view()
        SeparatedKits.requireClosable(assembly.separated(plant, order), reports.forOrder(plant, id))
        stockParts.giveBack(reading.group, plant, order, lots.leftovers(reading.group, plant, id), actor)
        writeOff(reading.group, plant, order, lost, actor)
        reservations.releaseRemaining(plant, id, order.materials.map { it.materialId })
        assembly.close(plant, id)
        starts.removeAll(plant, id)
        orders.markClosed(plant, id, actor, reason.text)
        audit.record(actor, AuditedOperation.ORDER_CLOSE, "$plant/$id", "OS ${order.number}: ${reason.text}")
        events.publishEvent(OrderClosed(plant, id))
        return orders.required(plant, id).view()
    }

    /**
     * O custo que o encerramento do intermediário calcula sem perda, com o serviço dos terceiros (R1-07), e o custo médio de cada
     * material da OS, para a tela somar a perda digitada (dia na fábrica, A2-24). Só para quem vê o custo das OS.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun closureCost(plant: PlantId, id: UUID, reading: RecordScope): ClosureEstimate {
        if (!reading.allowsField(Permission.ORDERS_COSTS)) forbidden()
        val order = orders.required(plant, id)
        if (!order.producesIntermediate) notFound("A OS não abastece um intermediário")
        val prices = materialCosts.average(reading.group, plant, order.materials.map { it.materialId }.toSet())
        val routed = external.routed(plant, order)
        return ClosureEstimate(calculated(plant, routed, emptyList()), prices, ClosureCost.service(routed))
    }

    /**
     * O custo informado ou, sem ele e com a OS liberada, o calculado com a perda do encerramento. Na OS já encerrada só o
     * informado conta, para a repetição com outro valor ser recusada.
     */
    private fun finalCost(plant: PlantId, order: ProductionOrder, typed: Money?, lost: List<ReportMaterial>) =
        typed ?: lost.takeIf { order.closesWithCost }?.let { calculated(plant, order, it) }

    private fun calculated(plant: PlantId, order: ProductionOrder, lost: List<ReportMaterial>): Money {
        val rows = reports.materials(plant, order.id)
        return ClosureCost.of(order, reports.forOrder(plant, order.id, rows), rows, lost, rates.rates(plant))
    }

    /** A perda do encerramento com o custo médio daquele momento. */
    private fun priced(group: GroupId, plant: PlantId, lost: List<ReportMaterial>): List<ReportMaterial> {
        if (lost.isEmpty()) return lost
        val prices = materialCosts.average(group, plant, lost.map { it.materialId }.toSet())
        return lost.map { it.copy(unitCost = prices[it.materialId]) }
    }

    /** A perda já com o custo ([priced]) sai do estoque com o id da OS como chave do apontamento; sem perda, nada muda. */
    private fun writeOff(group: GroupId, plant: PlantId, order: ProductionOrder, lines: List<ReportMaterial>, actor: Actor) {
        if (lines.isEmpty()) return
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.consume(group, plant, order.id, order.id, ReportMaterials.debit(order, lines), actor, occurredAt)
        orders.insertClosure(plant, order.id, lines)
    }

    private fun line(material: OrderMaterial) =
        ReservationLine(material.materialId, material.unitId, material.required, material.name, material.unitCode)
}
