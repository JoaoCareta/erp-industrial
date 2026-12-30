package erp.production.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.ExternalKitBacklog
import erp.production.api.InternalCostGate
import erp.production.api.MaterialCosts
import erp.production.api.StageHourlyRates
import erp.production.domain.Closure
import erp.production.domain.ClosureCost
import erp.production.domain.ClosureEstimate
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.forbidden
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** O custo com que o intermediário encerra ([ClosureCost]): a conta que a tela mostra antes e a que o encerramento grava em Custos. */
@Service
class ClosureCosts(
    private val orders: OrderRepository,
    private val external: ExternalKitBacklog,
    private val reports: StageReports,
    private val materials: MaterialCosts,
    private val rates: StageHourlyRates,
    private val gate: InternalCostGate,
) {
    /**
     * O custo que o encerramento do intermediário calcula sem perda, com o serviço dos terceiros (R1-07), e o custo médio de cada
     * material da OS, para a tela somar a perda digitada (dia na fábrica, A2-24). Só para quem vê o custo das OS.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun estimate(plant: PlantId, id: UUID, reading: RecordScope): ClosureEstimate {
        if (!reading.allowsField(Permission.ORDERS_COSTS)) forbidden()
        val order = orders.required(plant, id)
        if (!order.producesIntermediate) notFound("A OS não abastece um intermediário")
        val prices = materials.average(reading.group, plant, order.materials.map { it.materialId }.toSet())
        val routed = external.routed(plant, order)
        return ClosureEstimate(calculated(plant, routed, emptyList()), prices, ClosureCost.service(routed))
    }

    /** O que o encerramento da OS gravou, para a repetição se comparar com ele; nulo na OS aberta. */
    fun recorded(plant: PlantId, order: ProductionOrder): Closure? = order.closureReason?.let { reason ->
        Closure(reason, orders.closure(plant, order.id).associate { it.materialId to it.actual }, gate.finalTotal(plant, order.id))
    }

    /** Grava em Custos o custo final do intermediário: o informado ([typed]) ou, sem ele, o calculado com a perda do encerramento. */
    fun settle(plant: PlantId, order: ProductionOrder, typed: Money?, lost: List<ReportMaterial>) {
        if (order.producesIntermediate) gate.finalize(plant, order.id, typed ?: calculated(plant, order, lost))
    }

    /** A perda do encerramento com o custo médio daquele momento. */
    fun priced(group: GroupId, plant: PlantId, lost: List<ReportMaterial>): List<ReportMaterial> {
        if (lost.isEmpty()) return lost
        val prices = materials.average(group, plant, lost.map { it.materialId }.toSet())
        return lost.map { it.copy(unitCost = prices[it.materialId]) }
    }

    private fun calculated(plant: PlantId, order: ProductionOrder, lost: List<ReportMaterial>): Money {
        val rows = reports.materials(plant, order.id)
        return ClosureCost.of(order, reports.forOrder(plant, order.id, rows), rows, lost, rates.rates(plant))
    }
}
