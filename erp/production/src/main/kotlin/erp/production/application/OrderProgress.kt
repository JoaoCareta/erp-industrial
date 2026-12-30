package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetVersion
import erp.production.api.Execution
import erp.production.api.ExternalKitBacklog
import erp.production.api.PartnerStep
import erp.production.api.StageReport
import erp.production.domain.OrderInWork
import erp.production.domain.PartnerProgress
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.TakenParts
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyStock
import erp.stock.api.StockReservations
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * O único lugar que monta a [OrderInWork]: a OS com as separações dela (A2-31), o que terceiros fazem nela (dia na fábrica,
 * R1-07) e a perda depois do roteiro do produto (A1). Também dá o andamento dela: os apontamentos com a reserva que o Estoque
 * ainda guarda.
 */
@Component
class OrderProgress(
    private val stored: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val reservations: StockReservations,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val catalog: ProductionCatalog,
) {
    /** A OS [id]; com [lock], travada até o fim da transação antes de qualquer outra leitura. */
    fun order(plant: PlantId, id: UUID, lock: Boolean = false): OrderInWork =
        orders(plant, listOf(stored.required(plant, id, lock))).single()

    /** A mesma OS de [work] com o andamento relido, para quem acabou de gravar nele na mesma transação. */
    fun refreshed(plant: PlantId, work: OrderInWork): OrderInWork = orders(plant, listOf(work.order)).single()

    /** As [orders] com o andamento de cada uma, numa leitura de cada coisa para todas; sem OS, nenhuma leitura. */
    fun orders(plant: PlantId, orders: List<ProductionOrder>): List<OrderInWork> =
        if (orders.isEmpty()) emptyList() else orders(plant, orders, external.partnerSteps(plant, orders.map { it.id }))

    /** As [orders] com o andamento de cada uma, para quem já leu de Terceiros as etapas de todas elas ([partner], por OS). */
    fun orders(plant: PlantId, orders: List<ProductionOrder>, partner: Map<UUID, List<PartnerStep>>): List<OrderInWork> {
        val separations = assembly.forOrders(plant, orders.map { it.id })
        val lost = receipts.finishedLost(plant, orders.filter { it.finishedLossAllowed }.map { it.id })
        val legacy = legacyParts(orders, separations.keys)
        val work = orders.map {
            val steps = PartnerProgress(partner[it.id].orEmpty())
            val parts = legacy[SheetVersion(it.productId, it.version)] ?: it.pieces.map { piece -> piece.partId }
            OrderInWork(it, separations[it.id].orEmpty(), steps, lost.getOrDefault(it.id, 0), parts)
        }
        return withTakenParts(plant, work)
    }

    /**
     * As peças das fichas publicadas das [orders] antigas, que não as gravaram, só das que precisam delas: a que já tem separação
     * ([separated]) e a de unidades com roteiro do produto, onde a primeira separação ainda vai entrar. Sem
     * nenhuma, nada se lê; as OS de uma fábrica são todas do mesmo grupo.
     */
    private fun legacyParts(orders: List<ProductionOrder>, separated: Set<UUID>): Map<SheetVersion, List<UUID?>> {
        val old = orders.filter { it.lacksPartIds() && (it.id in separated || it.finishedLossAllowed) }
        if (old.isEmpty()) return emptyMap()
        return catalog.sheets(checkNotNull(old.first().groupId), old.map { SheetVersion(it.productId, it.version) }.toSet())
            .associate { sheet -> SheetVersion(sheet.product.productId, sheet.product.version) to sheet.pieces.map { it.partId } }
    }

    /**
     * As OS de [work] com as concluídas que cada separação antiga tirou da própria OS ([TakenParts]); os apontamentos e as
     * conferências só são lidos quando alguma levou mais peças do que gravou, só os dessas OS.
     */
    private fun withTakenParts(plant: PlantId, work: List<OrderInWork>): List<OrderInWork> {
        val unclear = work.filter(TakenParts::unclear).map { it.order.id }.toSet()
        if (unclear.isEmpty()) return work
        val reported = reports.forOrders(plant, unclear)
        val received = receipts.receivedAt(plant, unclear).groupBy { it.orderId }
        return work.map { known ->
            val id = known.order.id
            val checked = { until: Instant -> received[id].orEmpty().filter { it.at <= until }.sumOf { it.quantity.toLong() } }
            if (id in unclear) TakenParts.of(known, reported[id].orEmpty(), checked) else known
        }
    }

    /** O andamento da OS [work] com os apontamentos [recorded]. */
    fun of(plant: PlantId, work: OrderInWork, recorded: List<StageReport>): Execution {
        val id = work.order.id
        val own = listOf(work.order)
        val left = reservations.left(plant, listOf(id))[id].orEmpty()
        return RoutingProgress.of(work, recorded, left, covered(plant, own)[id], initialReserve(plant, own)[id])
    }

    /** O andamento das OS liberadas e abertas, com uma leitura de cada coisa para todas elas. */
    fun open(plant: PlantId): List<Execution> {
        val byOrder = reports.forOpenOrders(plant)
        val open = stored.released(plant)
        val released = orders(plant, open)
        val left = reservations.left(plant, open.map { it.id })
        val covered = covered(plant, open)
        val initial = initialReserve(plant, open)
        return released.map {
            val id = it.order.id
            RoutingProgress.of(it, byOrder[id].orEmpty(), left[id].orEmpty(), covered[id], initial[id])
        }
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
