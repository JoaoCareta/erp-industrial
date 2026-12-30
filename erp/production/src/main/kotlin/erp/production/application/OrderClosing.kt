package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.RecordScope
import erp.production.api.Consumption
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderView
import erp.production.domain.Closure
import erp.production.domain.ClosureCost
import erp.production.domain.ClosureMaterials
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.production.domain.SeparatedKits
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.stock.api.AssemblyStock
import erp.stock.api.OrderDebit
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Encerramento da OS: devolve o que sobrou ao Estoque, grava a perda e o custo final e fecha o que ficou aberto. */
@Service
class OrderClosing(
    private val orders: OrderRepository,
    private val progress: OrderProgress,
    private val costs: ClosureCosts,
    private val stock: ClosureStock,
    private val work: OpenWork,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Encerra a OS, recusada com kits ou peças ainda com terceiros (R1-07): devolve ao estoque as peças do estoque que
     * sobraram e lança a sobra do lote, baixa a perda de cada material conferido ([losses], Economia) com o custo médio do
     * momento, grava as perdas e devolve a reserva restante ([ClosureStock.giveBack]), e cancela separações abertas. Intermediários registram o custo final: o informado
     * ou, sem ele, o que o ERP calcula com a perda do encerramento e o serviço dos terceiros ([ClosureCost], dia na fábrica,
     * A2-23 e R1-07). Os inícios abertos da OS somem, sem fato: ninguém mais aponta nela. A repetição só vale com os
     * mesmos dados ([ClosureCosts.recorded]) e não grava de novo. As peças da OS travam antes dos materiais e, com ela já
     * encerrada, entram no total gravado das encerradas ([SettledParts], ADR 0045).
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
        val inWork = progress.order(plant, id, lock = true)
        val order = inWork.order
        val typed = order.finalCost(reading, totalCost)
        val lost = costs.priced(reading.group, plant, ClosureMaterials.of(order, losses))
        val closure = Closure(reason.text, lost.associate { it.materialId to it.actual }, typed)
        if (!inWork.close(closure, costs.recorded(plant, order), work.outstandingKits(plant, id))) return order.view()
        stock.lockParts(plant, order)
        costs.settle(plant, inWork, typed, lost)
        work.requireClosable(plant, inWork)
        stock.giveBack(reading.group, plant, inWork, lost, actor)
        work.cancel(plant, id)
        orders.markClosed(plant, id, actor, reason.text)
        stock.settle(plant, id)
        audit.record(actor, AuditedOperation.ORDER_CLOSE, "$plant/$id", "OS ${order.number}: ${reason.text}")
        events.publishEvent(OrderClosed(plant, id))
        return orders.required(plant, id).view()
    }
}

/** O que o encerramento devolve ao Estoque e tira dele, na transação dele e com a OS travada. */
@Component
class ClosureStock(
    private val orders: OrderRepository,
    private val completed: CompletedOrderParts,
    private val stockParts: OrderStockParts,
    private val reservations: StockReservations,
    private val settled: SettledParts,
    private val clock: Clock,
) {
    fun lockParts(plant: PlantId, order: ProductionOrder) = settled.lock(plant, order)

    /** Depois de tudo o que o encerramento muda na OS: a conta dela é a da OS encerrada. */
    fun settle(plant: PlantId, id: UUID) = settled.settle(plant, id)

    /**
     * As peças que sobraram ([OrderStockParts.giveBack], A2-26 (2)) entram antes de a perda sair e de a reserva restante voltar
     * (OS → peças → materiais).
     */
    fun giveBack(group: GroupId, plant: PlantId, work: OrderInWork, lost: List<ReportMaterial>, actor: Actor) {
        val order = work.order
        stockParts.giveBack(group, plant, work, completed.leftovers(group, plant, order.id), actor)
        writeOff(group, plant, order, lost, actor)
        reservations.releaseRemaining(plant, order.id, order.materials.map { it.materialId })
    }

    /**
     * A perda já com o custo ([ClosureCosts.priced]) sai do estoque com o id da OS como chave do apontamento; sem perda, nada
     * muda. A perda é de alguns materiais e a devolução, de todos: as contas de todos travam antes das duas.
     */
    private fun writeOff(group: GroupId, plant: PlantId, order: ProductionOrder, lines: List<ReportMaterial>, actor: Actor) {
        if (lines.isEmpty()) return
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.lock(plant, order.materials.map { it.materialId })
        reservations.consume(group, plant, listOf(OrderDebit(order.id, order.id, ReportMaterials.debit(order, lines))), actor, occurredAt)
        orders.insertClosure(plant, order.id, lines)
    }
}

/**
 * O trabalho em andamento da OS que o encerramento confere e cancela: os kits com terceiros, as separações do Planejamento e os
 * inícios do Kanban.
 */
@Component
class OpenWork(
    private val external: ExternalKitBacklog,
    private val assembly: AssemblyStock,
    private val reports: StageReports,
    private val starts: StageStarts,
) {
    fun outstandingKits(plant: PlantId, id: UUID): Long = external.outstandingKits(plant, id)

    fun requireClosable(plant: PlantId, work: OrderInWork) = SeparatedKits.requireClosable(work, reports.forOrder(plant, work.order.id))

    fun cancel(plant: PlantId, id: UUID) {
        assembly.close(plant, id)
        starts.removeAll(plant, id)
    }
}
