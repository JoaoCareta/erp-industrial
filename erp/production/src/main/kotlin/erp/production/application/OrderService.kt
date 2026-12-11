package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.SheetVersion
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderView
import erp.production.api.PieceInput
import erp.production.api.ProductionOrders
import erp.production.domain.MaterialNeed
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.CompletedParts
import erp.stock.api.OrderNumbers
import erp.stock.api.OrderParts
import erp.stock.api.StockReservations
import erp.stock.api.WaitingOrders
import erp.stock.api.WaitingReservation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/** Os materiais de [quantity] kits da ficha publicada, com a placa do corte pelo corte inteiro (composição, decisão 2). */
internal fun ProductionSheet.orderMaterials(quantity: Int): List<OrderMaterial> = ProductionOrder.materials(
    materials.map { MaterialNeed(it.materialId, it.name, it.unitId, it.unitCode, it.perKit, it.loosePerKit, it.cuts) },
    quantity,
)

/** As peças da OS criada da ficha publicada, com o insumo de cada uma para a baixa automática. */
internal fun ProductionSheet.orderPieces(): List<OrderPiece> = pieces.map { piece ->
    val inputs = piece.inputs.map { PieceInput(it.materialId, it.step, it.perPiece, it.piecesPerPlate, it.platesPerCut) }
    OrderPiece(piece.name, piece.perKit, piece.steps, piece.partId, inputs)
}

/** O intermediário que a OS criada da ficha publicada abastece, quando ela tem saída. */
internal fun ProductionSheet.orderOutput(): OrderOutput? =
    output?.let { OrderOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }

/** A OS de [quantity] kits que a ficha publicada criaria, antes de existir (sem id nem número): a prévia da Nova OS. */
internal fun ProductionSheet.draftOrder(quantity: Int) = ProductionOrder(
    UUID(0, 0), 0, product.productId, product.code, product.name, product.version, quantity, Instant.EPOCH, null,
    orderPieces(), orderMaterials(quantity), output = orderOutput(), productSteps = productSteps,
)

/** As [completed] e as [assembled] de cada peça, juntas; a que falta num dos mapas conta zero. */
private fun orderParts(completed: Map<UUID, Long>, assembled: Map<UUID, Long>): Map<UUID, OrderParts> =
    (completed.keys + assembled.keys).associateWith { OrderParts(completed.getOrDefault(it, 0), assembled.getOrDefault(it, 0)) }

/** Leitura e bloqueio das OS, também para os outros módulos. Criar, liberar e encerrar ficam em [OrderLifecycle]. */
@Service
class OrderService(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val catalog: ProductionCatalog,
    private val reservations: StockReservations,
    private val external: ExternalKitBacklog,
    private val assembly: AssemblyStock,
) : ProductionOrders,
    CompletedParts {
    fun aggregate(plant: PlantId, id: UUID, lock: Boolean = false): ProductionOrder = orders.required(plant, id, lock)

    override fun released(plant: PlantId): List<OrderView> = views(plant, orders.released(plant))

    override fun assemblyChoices(plant: PlantId, product: UUID, version: Int): List<OrderView> =
        views(plant, orders.assemblyChoices(plant, product, version))

    override fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long> = orders.numbers(plant, ids)

    fun page(plant: PlantId, before: Long?, limit: Int): List<OrderView> = views(plant, orders.page(plant, before, limit))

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

    override fun receivedKits(plant: PlantId, order: UUID): Int = receipts.received(plant, order)

    override fun receivedKits(plant: PlantId, ids: Collection<UUID>): Map<UUID, Int> =
        receipts.received(plant, ids).let { found -> ids.associateWith { found[it] ?: 0 } }

    /**
     * As peças das OS de kits ([OrderParts]): as concluídas ([ProductionOrder.completedParts]) e as que os kits montaram
     * ([ProductionOrder.assembledParts]), com os kits do roteiro de cada OS, conferidos ou, com roteiro do produto, embalados
     * ([ReceiptPolicy.routed]). Uma peça de montagem entra na última etapa; a OS de intermediário abastece só o material na
     * conferência.
     */
    override fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts> {
        val progress = reports.assemblyProgress(plant).groupBy { it.order }
        val received = receipts.received(plant)
        val reported = orders.assemblyOrders(plant, progress.keys + received.keys)
        val legacy = catalog.sheets(group, reported.filter { it.lacksPartIds() }.map { SheetVersion(it.productId, it.version) }.toSet())
            .associateBy { SheetVersion(it.product.productId, it.product.version) }
        val partsOf = { order: ProductionOrder -> legacy.getValue(SheetVersion(order.productId, order.version)).pieces.map { it.partId } }
        val ids = reported.map { it.id }
        val kits = ReceiptPolicy.routed(reported, received, external.returnedKits(plant, ids), assembly.forOrders(plant, ids), progress)
        return orderParts(
            ProductionOrder.completedParts(reported, progress, partsOf),
            ProductionOrder.assembledParts(reported, progress, kits, partsOf),
        )
    }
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
