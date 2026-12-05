package erp.outsourcing.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.StockCatalog
import erp.outsourcing.api.LotDispatched
import erp.outsourcing.api.LotReturned
import erp.outsourcing.api.LotSupplemented
import erp.outsourcing.api.PendingLot
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.production.api.ExternalKitBacklog
import erp.production.api.KitReceiving
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.notFound
import erp.stock.api.MaterialStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Saldo pendente de um lote, como guardado na visão de saldos da Terceirização. */
data class PendingBalance(
    val shipmentId: UUID,
    val lotNumber: Long,
    val orderId: UUID,
    val partner: String,
    val unit: ContractUnit,
    val quantity: Int,
    val pending: Int,
)

interface ExternalLotRepository {
    /** Lotes da fábrica, do envio mais recente para o mais antigo; com [id], somente aquele lote. */
    fun lots(plant: PlantId, id: UUID? = null): List<ExternalLot>

    /** Lotes do envio mais recente para o mais antigo; [search] procura OS, lote, peça ou terceiro. */
    fun page(plant: PlantId, search: String?, cursor: String?): Page<ExternalLot>

    /** Totais de todos os lotes por unidade de contrato, para o resumo que a página não cobre. */
    fun summary(plant: PlantId): List<LotSummary>

    fun orderOf(plant: PlantId, shipment: UUID): UUID?

    fun pendingKits(plant: PlantId, order: UUID): Long

    fun returnedKits(plant: PlantId, order: UUID): Long

    fun pendingPieces(plant: PlantId, order: UUID, pieceIndex: Int): Long

    fun pending(plant: PlantId): List<PendingBalance>

    fun insert(plant: PlantId, id: UUID, dispatch: Dispatch, label: LotLabel, target: ReturnTarget?, actor: Actor)

    fun insert(plant: PlantId, shipment: UUID, delivery: Delivery, movement: UUID?, kitOrder: UUID?, actor: Actor)

    fun release(plant: PlantId, shipment: UUID, on: LocalDate, event: UUID)

    fun insert(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor)
}

/** [registered]: a peça da OS está ligada a uma peça cadastrada; sem vínculo, não vai a terceiros. */
data class DispatchPiece(val name: String, val registered: Boolean)

data class DispatchOrder(val id: UUID, val number: Long, val productName: String, val pieces: List<DispatchPiece>)

/** Modelo de leitura de um lote, com o nome da peça (ou do kit) e o número da OS. */

/** OS e nome da peça (ou do produto do kit) gravados no envio: a busca da lista não lê as tabelas da produção. */
data class LotLabel(val orderNumber: Long, val name: String)

/** Totais de uma unidade de contrato (kit ou peça) somando todos os lotes da fábrica. */
data class LotSummary(val contractUnit: String, val lots: Long, val planned: Long, val delivered: Long, val pending: Long, val lost: Long)

data class Shipment(
    val id: UUID,
    val orderId: UUID,
    val pieceIndex: Int,
    val piece: String,
    val number: Long,
    val partner: String,
    val date: LocalDate,
    val quantity: Int,
    val unitPrice: String?,
    val deliveries: List<Delivery>,
    val contractUnit: String,
    val releasedOn: LocalDate?,
    val supplements: List<Supplement>,
    val lotNumber: Long,
    val releaseOnCompletion: Boolean,
    val delivered: Int,
    val withPartner: Long,
    val pending: Long,
    val serviceOnReturned: String?,
) {
    companion object {
        fun of(lot: ExternalLot, order: OrderView) = with(lot) {
            val name = if (unit == ContractUnit.KIT) order.productName else order.pieces[pieceIndex].name
            Shipment(
                id = id,
                orderId = orderId,
                pieceIndex = pieceIndex,
                piece = name,
                number = order.number,
                partner = partner,
                date = date,
                quantity = quantity,
                unitPrice = unitPrice.toString(),
                deliveries = deliveries,
                contractUnit = unit.key,
                releasedOn = releasedOn,
                supplements = supplements,
                lotNumber = lotNumber,
                releaseOnCompletion = releaseOnCompletion,
                delivered = delivered,
                withPartner = withPartner,
                pending = pending,
                serviceOnReturned = serviceOnReturned.toString(),
            )
        }
    }
}

/** Envio de peças ou kits a terceiros, devoluções, perdas e complementos, sempre sob o bloqueio da OS. */
@Service
class OutsourcingService(
    private val lots: ExternalLotRepository,
    private val orders: ProductionOrders,
    private val catalog: StockCatalog,
    private val stock: MaterialStock,
    private val receipts: KitReceiving,
    private val events: ApplicationEventPublisher,
) {
    fun choices(plant: PlantId): List<DispatchOrder> = orders.released(plant).map { order ->
        DispatchOrder(order.id, order.number, order.productName, order.pieces.map { DispatchPiece(it.name, it.partId != null) })
    }

    /** O preço unitário e o serviço reconhecido revelam um ao outro pela quantidade: aparecem juntos ou nenhum aparece. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(plant: PlantId, scope: RecordScope, search: String?, cursor: String?): Page<Shipment> {
        val page = lots.page(plant, Search.of(search), cursor)
        val index = page.items.map { it.orderId }.distinct().associateWith { orders.get(plant, it) }
        return page.map { rows -> rows.map { projected(scope, Shipment.of(it, index.getValue(it.orderId))) } }
    }

    /** Um lote pelo id: um link pode apontar para fora da página consultada. */
    fun shipment(plant: PlantId, scope: RecordScope, id: UUID): Shipment {
        val lot = lots.lots(plant, id).singleOrNull() ?: throw DomainError.NotFound("Lote não encontrado")
        return projected(scope, Shipment.of(lot, orders.get(plant, lot.orderId)))
    }

    private fun projected(scope: RecordScope, shipment: Shipment): Shipment {
        val money = scope.shows(Permission.OUTSOURCING_COSTS, Permission.OUTSOURCING_PRICES)
        return if (money) shipment else shipment.copy(unitPrice = null, serviceOnReturned = null)
    }

    fun summary(plant: PlantId): List<LotSummary> = lots.summary(plant)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun dispatch(group: GroupId, plant: PlantId, id: UUID, dispatch: Dispatch, actor: Actor): Shipment {
        val order = orders.lock(plant, dispatch.orderId)
        val piece = if (dispatch.unit == ContractUnit.PIECE) {
            ensureNotNull(order.pieces.getOrNull(dispatch.pieceIndex)) { "Peça ausente da OS" }
        } else {
            null
        }
        lots.lots(plant, id).singleOrNull()?.let {
            it.requireSameAs(dispatch)
            return Shipment.of(it, order)
        }
        val capacity = if (piece == null) {
            receipts.balance(plant, order).remaining - lots.pendingKits(plant, order.id)
        } else {
            order.quantity.toLong() * piece.perKit - lots.pendingPieces(plant, order.id, dispatch.pieceIndex)
        }
        dispatch.requireFits(order.status == OrderStatus.RELEASED, order.output != null, capacity)
        val target = piece?.let {
            ReturnTarget.forPiece(
                it.name,
                it.partId,
                catalog.list(group).map { item ->
                    item.name to
                        ReturnTarget(item.id, item.unitId)
                },
            )
        }
        lots.insert(plant, id, dispatch, LotLabel(order.number, piece?.name ?: order.productName), target, actor)
        events.publishEvent(LotDispatched(plant, id, dispatch.orderId, dispatch.quantity))
        return Shipment.of(lots.lots(plant, id).single(), order)
    }

    /** Peças devolvidas entram no estoque do material; kits devolvidos entram como kits prontos da OS. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(group: GroupId, plant: PlantId, shipment: UUID, delivery: Delivery, actor: Actor, actorName: String): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(delivery)) return Shipment.of(lot, order)
        lot.requireAccepts(delivery)
        val kit = lot.unit == ContractUnit.KIT
        val target = lot.target
        val movement = if (delivery.returned > 0 && !kit && target != null) {
            UUID.randomUUID().also {
                stock.receive(group, plant, target.material, it, actor, delivery.returned.toBigDecimal(), target.unit)
            }
        } else {
            null
        }
        val receipt = if (kit && delivery.returned > 0) {
            UUID.randomUUID().also { receipts.receiveExternal(plant, lot.orderId, it, delivery.returned, actor, actorName) }
        } else {
            null
        }
        lots.insert(plant, shipment, delivery.copy(kitReceiptId = receipt), movement, receipt?.let { lot.orderId }, actor)
        lot.completionOn(delivery)?.let { lots.release(plant, shipment, it, delivery.id) }
        events.publishEvent(LotReturned(plant, shipment, delivery.returned, delivery.lost))
        return Shipment.of(lots.lots(plant, shipment).single(), order)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun supplement(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(supplement)) return Shipment.of(lot, order)
        lot.requireAccepts(supplement)
        lots.insert(plant, shipment, supplement, actor)
        events.publishEvent(LotSupplemented(plant, shipment, supplement.quantity))
        return Shipment.of(lots.lots(plant, shipment).single(), order)
    }

    private fun locked(plant: PlantId, shipment: UUID): Pair<ExternalLot, OrderView> {
        val orderId = lots.orderOf(plant, shipment) ?: notFound("Remessa ausente nesta fábrica")
        val order = orders.lock(plant, orderId)
        return lots.lots(plant, shipment).single() to order
    }
}

/** Kits ainda com terceiros, que a Produção reserva antes de aceitar conferências internas. Não lê as OS, para não formar ciclo. */
@Service
class OutsourcedKits(private val lots: ExternalLotRepository) : ExternalKitBacklog {
    override fun outstandingKits(plant: PlantId, order: UUID): Long = lots.pendingKits(plant, order)

    override fun returnedKits(plant: PlantId, order: UUID): Long = lots.returnedKits(plant, order)
}

/** Lotes pendentes por terceiro, publicados para o Painel. */
@Service
class PendingServiceQuery(private val lots: ExternalLotRepository, private val orders: ProductionOrders) : PendingServices {
    override fun groups(plant: PlantId): List<ServiceGroup> {
        val pending = lots.pending(plant)
        val numbers = orders.numbers(plant, pending.map { it.orderId }.toSet())
        return pending
            .sortedWith(compareBy({ it.partner }, { it.unit.key }, { numbers[it.orderId] }, { it.shipmentId }))
            .groupBy({ it.partner to if (it.unit == ContractUnit.KIT) "kit" else "peça" }) {
                PendingLot(it.shipmentId, it.lotNumber, it.orderId, numbers.getValue(it.orderId), it.quantity, it.pending)
            }
            .map { (key, rows) -> ServiceGroup(key.first, key.second, rows) }
    }
}
