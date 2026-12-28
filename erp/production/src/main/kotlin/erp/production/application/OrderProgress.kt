package erp.production.application

import erp.production.api.Execution
import erp.production.api.ExternalKitBacklog
import erp.production.api.StageReport
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyStock
import erp.stock.api.StockReservations
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * A OS como o roteiro a lê, com os kits das separações dela (A2-31) e as etapas que terceiros fazem (dia na fábrica, R1-07), e o
 * andamento dela: os apontamentos com a reserva que o Estoque ainda guarda.
 */
@Component
class OrderProgress(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
) {
    /** A OS [id]; com [lock], travada até o fim da transação antes de qualquer outra leitura. */
    fun order(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder =
        external.routed(plant, assembly.separated(plant, orders.required(plant, id, lock)))

    /** O andamento da [order] com os apontamentos [recorded]. */
    fun of(plant: PlantId, order: ProductionOrder, recorded: List<StageReport>): Execution {
        val (id, own) = order.id to listOf(order)
        val left = reservations.left(plant, listOf(id))[id].orEmpty()
        return RoutingProgress.of(order, recorded, left, covered(plant, own)[id], initialReserve(plant, own)[id])
    }

    /** O andamento das OS liberadas e abertas, com uma leitura de cada coisa para todas elas. */
    fun open(plant: PlantId): List<Execution> {
        val byOrder = reports.forOpenOrders(plant)
        val open = orders.released(plant)
        val separations = assembly.forOrders(plant, open.map { it.id })
        val released = external.routed(plant, open.map { it.withSeparations(separations.getOrDefault(it.id, emptyList())) })
        val left = reservations.left(plant, released.map { it.id })
        val covered = covered(plant, released)
        val initial = initialReserve(plant, released)
        return released.map { RoutingProgress.of(it, byOrder[it.id].orEmpty(), left[it.id].orEmpty(), covered[it.id], initial[it.id]) }
    }

    /**
     * O que já cobre cada material das OS de [orders] liberadas com falta ([ProductionOrder.shortages]), para a falta que resta. A
     * OS sem falta não consulta o Estoque e fica de fora.
     */
    private fun covered(plant: PlantId, orders: List<ProductionOrder>): Map<UUID, Map<UUID, Quantity>> {
        val short = orders.filter { it.shortages.isNotEmpty() }.map { it.id }
        if (short.isEmpty()) return emptyMap()
        val found = reservations.reserved(plant, short)
        return short.associateWith { found[it].orEmpty() }
    }

    /** A reserva inicial de cada material das OS de [orders], sem o que as peças do estoque pouparam; vazia na OS sem reserva (achado 12). */
    private fun initialReserve(plant: PlantId, orders: List<ProductionOrder>): Map<UUID, Map<UUID, Quantity>> {
        val found = reservations.reserved(plant, orders.map { it.id }, initial = true)
        return orders.associate { it.id to found[it.id].orEmpty() }
    }
}

/** A [order] com os kits que as separações dela puseram no roteiro do produto (A2-31). */
internal fun AssemblyStock.separated(plant: PlantId, order: ProductionOrder) = order.withSeparations(forOrder(plant, order.id))

/** A [order] com as etapas que terceiros fazem nela (dia na fábrica, R1-07), como o roteiro a lê. */
internal fun ExternalKitBacklog.routed(plant: PlantId, order: ProductionOrder) = routed(plant, listOf(order)).single()

/** As [orders] com as etapas que terceiros fazem em cada uma (R1-07), numa leitura só; sem OS, nenhuma leitura. */
internal fun ExternalKitBacklog.routed(plant: PlantId, orders: List<ProductionOrder>): List<ProductionOrder> {
    if (orders.isEmpty()) return orders
    val steps = partnerSteps(plant, orders.map { it.id })
    return orders.map { it.withPartners(steps[it.id].orEmpty()) }
}
