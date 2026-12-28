package erp.production.application

import erp.engineering.api.ProductionSheet
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderView
import erp.production.api.PieceInput
import erp.production.api.ProductionOrders
import erp.production.api.SeparableOrder
import erp.production.api.SeparationRoute
import erp.production.api.StageReport
import erp.production.domain.MaterialNeed
import erp.production.domain.OrderFilter
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.SeparatedKits
import erp.production.domain.withFinishedLoss
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.InternalProductionStock
import erp.stock.api.OrderNumbers
import erp.stock.api.StockReservations
import erp.stock.api.WaitingOrders
import erp.stock.api.WaitingReservation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/** Os materiais de [quantity] kits da ficha publicada, com o insumo que rende peças pelo ciclo inteiro (composição, decisão 2). */
internal fun ProductionSheet.orderMaterials(quantity: Int): List<OrderMaterial> = ProductionOrder.materials(
    materials.map { MaterialNeed(it.materialId, it.name, it.unitId, it.unitCode, it.perKit, it.loosePerKit, it.cuts) },
    quantity,
)

/** As peças da OS criada da ficha publicada, com o insumo de cada uma para a baixa automática. */
internal fun ProductionSheet.orderPieces(): List<OrderPiece> = pieces.map { piece ->
    val inputs = piece.inputs.map { PieceInput(it.materialId, it.step, it.perPiece, it.piecesPerPlate, it.platesPerCut) }
    OrderPiece(piece.name, piece.perKit, piece.steps, piece.partId, inputs)
}

/** Os produtos por unidade do kit que a OS de kit de produtos copia da ficha publicada (ADR 0028). */
internal fun ProductionSheet.orderBundleLines(): List<OrderBundleLine> =
    bundleLines.map { OrderBundleLine(it.productId, it.code, it.name, it.perBundle) }

/** O intermediário que a OS criada da ficha publicada abastece, quando ela tem saída. */
internal fun ProductionSheet.orderOutput(): OrderOutput? =
    output?.let { OrderOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }

/** A OS de [quantity] kits que a ficha publicada criaria, antes de existir (sem id nem número): a prévia da Nova OS. */
internal fun ProductionSheet.draftOrder(quantity: Int) = ProductionOrder(
    UUID(0, 0), 0, product.productId, product.code, product.name, product.version, quantity, Instant.EPOCH, null,
    orderPieces(), orderMaterials(quantity), output = orderOutput(), productSteps = productSteps, bundleLines = orderBundleLines(),
)

/**
 * Leitura e bloqueio das OS, também para os outros módulos. Criar, liberar e encerrar ficam em [OrderCreation], [OrderRelease] e
 * [OrderClosing].
 */
@Service
class OrderService(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val reservations: StockReservations,
    private val external: ExternalKitBacklog,
    private val internal: InternalProductionStock,
    private val parts: CompletedOrderParts,
) : ProductionOrders {
    fun aggregate(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder = orders.required(plant, id, lock)

    override fun released(plant: PlantId): List<OrderView> = views(plant, orders.released(plant))

    override fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<OrderView> =
        views(plant, orders.assemblyChoices(plant, product, version))

    override fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long> = orders.numbers(plant, ids)

    /** A página com o andamento de cada OS: o que já foi conferido dela ([OrderView.checked]), numa leitura por destino. */
    fun page(plant: PlantId, filter: OrderFilter, before: Long?, limit: Int): List<OrderView> {
        val page = orders.page(plant, filter, before, limit)
        val (intermediate, kits) = page.partition { it.producesIntermediate }
        val checked = internal.settled(plant, intermediate.map { it.id }) +
            receipts.received(plant, kits.map { it.id }).mapValues { it.value.toLong() }
        return views(plant, page).map { it.copy(checked = checked.getOrDefault(it.id, 0)) }
    }

    override fun get(plant: PlantId, id: UUID): OrderView = views(plant, listOf(aggregate(plant, id))).single()

    /** A falta que resta das OS liberadas com falta, pelo reservado de agora, lido de uma vez (composição, 5.7). */
    fun views(plant: PlantId, list: List<ProductionOrder>): List<OrderView> {
        val waiting = list.filter { it.waits }.map { it.id }
        val reserved = reservations.reserved(plant, waiting)
        val adjusted = reports.adjusted(plant, waiting)
        return list.map { it.view(reserved[it.id].orEmpty(), adjusted[it.id].orEmpty()) }
    }

    override fun views(plant: PlantId, ids: Set<UUID>): Map<UUID, OrderView> = views(plant, orders.orders(plant, ids)).associateBy { it.id }

    /** Comandos operacionais bloqueiam a OS antes dos materiais e do produto acabado. */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lock(plant: PlantId, id: UUID): OrderView = aggregate(plant, id, lock = true).view()

    override fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder> = parts.separable(group, plant)

    override fun receivedKits(plant: PlantId, ids: Collection<UUID>): Map<UUID, Int> =
        receipts.received(plant, ids).let { found -> ids.associateWith { found[it] ?: 0 } }

    override fun waitingAt(plant: PlantId, id: UUID, pieceIndex: Int, stepIndex: Int?): Long =
        PartnerWork.waiting(external.routed(plant, aggregate(plant, id)), reports.forOrder(plant, id), pieceIndex, stepIndex)
}

/** Implementa a fila do Estoque (ADR 0002): as OS liberadas com falta dos materiais, na ordem de liberação (composição, 5.7). */
@Service
class OrderWaitingList(private val orders: OrderRepository, private val reports: StageReports) : WaitingOrders {
    /** O necessário de cada OS soma a perda líquida dela, para o que chega cobrir também a perda (Correção 1 da Fase 7). */
    override fun waiting(plant: PlantId, materials: Collection<UUID>): List<WaitingReservation> {
        val among = materials.toSet()
        val waiting = orders.waiting(plant, among)
        val adjusted = reports.adjusted(plant, waiting.map { it.id })
        return waiting.flatMap { it.waiting(among, adjusted[it.id].orEmpty()) }
    }
}

/** Implementa os números das OS para o Estoque (ADR 0002): a reserva liberada e o histórico da peça dizem qual OS foi. */
@Service
class StockOrderNumbers(private val orders: OrderRepository) : OrderNumbers {
    override fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long> = orders.numbers(plant, ids)
}

/** A separação do Planejamento na OS com roteiro do produto ([SeparatedKits], A2-31), sobre os apontamentos da OS. */
@Service
class SeparatedKitRoute(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val receipts: KitReceiptRepository,
) : SeparationRoute {
    /** A OS com as separações e as etapas feitas por terceiros (R1-07): as devolvidas na última etapa das peças fecham kits. */
    private fun routed(plant: PlantId, id: UUID) = external.routed(plant, assembly.separated(plant, orders.required(plant, id)))

    override fun requireSeparable(plant: PlantId, id: UUID, kits: Int, held: Map<UUID, Int>) =
        SeparatedKits.requireSeparable(routed(plant, id), reports.forOrder(plant, id), kits, held)

    override fun requireCancellable(plant: PlantId, id: UUID, separation: UUID) =
        SeparatedKits.requireCancellable(routed(plant, id), reports.forOrder(plant, id), separation)

    /**
     * Depois do apontamento, do estorno ou da perda depois do roteiro ([reports], os da [order] já com ele) e antes do fato:
     * grava em cada separação ativa os kits perdidos no roteiro do produto, depois dele (A1) e no terceiro que saem dela
     * ([SeparatedKits.lost], R2-03); sem separação ativa, nada lê.
     */
    fun lose(plant: PlantId, order: ProductionOrder, reports: List<StageReport>) {
        if (order.separations.all { it.cancelled }) return
        val routed = order.withFinishedLoss { receipts.finishedLost(plant, order.id) }
        val lost = SeparatedKits.lost(routed, reports, receipts.received(plant, order.id))
        if (lost.isNotEmpty()) assembly.lose(plant, order.id, lost)
    }
}
