package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.SheetVersion
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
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
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.StepTotal
import erp.production.domain.withFinishedLoss
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.CompletedParts
import erp.stock.api.InternalProductionStock
import erp.stock.api.OrderNumbers
import erp.stock.api.OrderParts
import erp.stock.api.Separation
import erp.stock.api.StockReservations
import erp.stock.api.WaitingOrders
import erp.stock.api.WaitingReservation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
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
 * As [completed], as [assembled], as [held] (por OS) e as [separated] de cada peça, juntas; a que falta num dos mapas conta
 * zero.
 */
private fun orderParts(
    completed: Map<UUID, Long>,
    assembled: Map<UUID, Long>,
    held: Map<UUID, Map<UUID, Long>>,
    separated: Map<UUID, Long>,
): Map<UUID, OrderParts> {
    val holding = held.values.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { (_, amounts) -> amounts.sum() }
    return (completed.keys + assembled.keys + holding.keys + separated.keys).associateWith {
        OrderParts(completed.getOrDefault(it, 0), assembled.getOrDefault(it, 0), holding.getOrDefault(it, 0), separated.getOrDefault(it, 0))
    }
}

/**
 * As OS de kits com o que as peças delas leem: o avanço, os kits que levam as peças do roteiro (com os mandados a terceiros na
 * remessa por kit, R1-07), as separações e a peça de cada linha.
 */
private class Lots(
    val orders: List<ProductionOrder>,
    val progress: Map<UUID, List<StepTotal>>,
    val kits: Map<UUID, Long>,
    val separations: Map<UUID, List<Separation>>,
    val partsOf: (ProductionOrder) -> List<UUID?>,
) {
    fun held() = ProductionOrder.heldParts(orders, progress, kits, separations, partsOf)

    /** A sobra do lote da OS [id] ([ProductionOrder.leftoverParts]); a OS sem peça concluída nem recebida não tem sobra. */
    fun leftovers(id: UUID) = orders.find { it.id == id }
        ?.let { ProductionOrder.leftoverParts(it, progress, kits, separations.getOrDefault(id, emptyList()), partsOf) }.orEmpty()
}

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
    private val internal: InternalProductionStock,
) : ProductionOrders,
    CompletedParts {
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

    override fun receivedKits(plant: PlantId, ids: Collection<UUID>): Map<UUID, Int> =
        receipts.received(plant, ids).let { found -> ids.associateWith { found[it] ?: 0 } }

    /**
     * As peças das OS de kits ([OrderParts]): as concluídas ([ProductionOrder.completedParts]) e as que os kits montaram
     * ([ProductionOrder.assembledParts]), com os kits do roteiro de cada OS, conferidos ou, com roteiro do produto, tomados pela
     * 1ª etapa dele ([ReceiptPolicy.routed]), e as prontas do estoque que as OS abertas guardam ([ProductionOrder.heldParts]).
     * Uma peça de montagem entra na última etapa; a OS de intermediário abastece só o material na conferência.
     */
    override fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts> {
        val lots = lots(group, plant)
        return orderParts(
            ProductionOrder.completedParts(lots.orders, lots.progress, lots.partsOf),
            ProductionOrder.assembledParts(lots.orders, lots.progress, lots.kits, lots.separations, lots.partsOf),
            lots.held(),
            ProductionOrder.separatedParts(lots.orders, lots.progress, lots.separations, lots.partsOf),
        )
    }

    /**
     * As prontas que cada OS guarda e, na OS liberada, os kits que a separação ainda leva a ela ([SeparatedKits.room]), com as
     * etapas feitas por terceiros (R1-07).
     */
    override fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder> {
        val lots = lots(group, plant)
        val held = lots.held()
        val reported = reports.forOpenOrders(plant)
        return external.routed(plant, lots.orders.filter { it.status == OrderStatus.RELEASED }).associate { order ->
            val parts = held.getOrDefault(order.id, emptyMap())
            val separated = order.withSeparations(lots.separations[order.id].orEmpty())
            order.id to SeparableOrder(parts, SeparatedKits.room(separated, reported[order.id].orEmpty(), parts))
        }
    }

    override fun sendableKits(plant: PlantId, id: UUID): Long =
        PartnerWork.sendableKits(external.routed(plant, aggregate(plant, id)), reports.forOrder(plant, id))

    override fun waitingAt(plant: PlantId, id: UUID, pieceIndex: Int, stepIndex: Int): Long =
        PartnerWork.waiting(external.routed(plant, aggregate(plant, id)), reports.forOrder(plant, id), pieceIndex, stepIndex)

    /** O que sobra do lote da OS [id] ao encerrá-la, por peça cadastrada (A2-26 (2)): vira "Sobra da OS" no estoque. */
    fun leftovers(group: GroupId, plant: PlantId, id: UUID): Map<UUID, Long> = lots(group, plant).leftovers(id)

    /**
     * O avanço das OS de kits, com as devolvidas de terceiros como concluídas na etapa delas (R1-07): na última etapa, contam
     * como produzidas e os kits as usam. Terceiros é lido pelas OS abertas e pelas que já têm apontamento ou conferência.
     */
    private fun lots(group: GroupId, plant: PlantId): Lots {
        val steps = reports.assemblyProgress(plant)
        val received = receipts.received(plant)
        val open = orders.released(plant)
        val partner = external.partnerSteps(plant, (steps.map { it.order } + received.keys + open.map { it.id }).toSet())
        val progress = (steps + PartnerWork.progress(partner)).groupBy { it.order }
        val holding = open.filter { it.stockParts.isNotEmpty() }.map { it.id }
        val sent = PartnerWork.sentKits(partner)
        val reported = orders.assemblyOrders(plant, progress.keys + received.keys + holding + sent.keys)
            .map { it.withPartners(partner[it.id].orEmpty()) }
        val legacy = catalog.sheets(group, reported.filter { it.lacksPartIds() }.map { SheetVersion(it.productId, it.version) }.toSet())
            .associateBy { SheetVersion(it.product.productId, it.product.version) }
        val partsOf = { order: ProductionOrder -> legacy.getValue(SheetVersion(order.productId, order.version)).pieces.map { it.partId } }
        val ids = reported.map { it.id }
        val separations = assembly.forOrders(plant, ids)
        val returned = external.returnedKits(plant, ids)
        val kits = ReceiptPolicy.routed(reported, received, returned, sent, separations, progress)
        return Lots(reported, progress, kits, separations, partsOf)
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
