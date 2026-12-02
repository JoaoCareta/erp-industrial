package erp.outsourcing.application

import erp.access.api.RecordScope
import erp.engineering.api.StockCatalog
import erp.outsourcing.api.LotReturned
import erp.outsourcing.api.PendingLot
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.outsourcing.domain.lotConflict
import erp.production.api.ExternalKitBacklog
import erp.production.api.KitReceiving
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantChanged
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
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

    fun orderOf(plant: PlantId, shipment: UUID): UUID?

    fun pendingKits(plant: PlantId, order: UUID): Long

    fun pendingPieces(plant: PlantId, order: UUID, pieceIndex: Int): Long

    fun pending(plant: PlantId): List<PendingBalance>

    fun insert(plant: PlantId, id: UUID, dispatch: Dispatch, target: ReturnTarget?, actor: Actor)

    fun insert(plant: PlantId, shipment: UUID, delivery: Delivery, movement: UUID?, kitOrder: UUID?, actor: Actor)

    fun release(plant: PlantId, shipment: UUID, on: LocalDate, event: UUID)

    fun insert(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor)
}

data class DispatchPiece(val name: String)

data class DispatchOrder(val id: UUID, val number: Long, val productName: String, val pieces: List<DispatchPiece>)

/** Modelo de leitura de um lote, com o nome da peça (ou do kit) e o número da OS. */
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
    val remaining: Long,
    val serviceOnReturned: String?,
) {
    companion object {
        fun of(lot: ExternalLot, order: OrderView) = with(lot) {
            val name = if (unit == ContractUnit.kit) order.productName else order.pieces[pieceIndex].name
            Shipment(
                id, orderId, pieceIndex, name, order.number, partner, date, quantity, unitPrice.toPlainString(), deliveries, unit.name,
                releasedOn, supplements, lotNumber, releaseOnCompletion, delivered, withPartner, pending, withPartner,
                serviceOnReturned.toPlainString(),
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
    fun choices(plant: PlantId): List<DispatchOrder> = orders.list(plant).filter { it.status == OrderStatus.released }.map { order ->
        DispatchOrder(order.id, order.number, order.productName, order.pieces.map { DispatchPiece(it.name) })
    }

    /** O preço unitário e o serviço reconhecido revelam um ao outro pela quantidade: aparecem juntos ou nenhum aparece. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(plant: PlantId, scope: RecordScope): List<Shipment> {
        val money = scope.legacy || (scope.allowsField("outsourcing.data.costs") && scope.allowsField("outsourcing.data.prices"))
        val index = orders.list(plant).associateBy { it.id }
        return lots.lots(plant).map { lot ->
            val shipment = Shipment.of(lot, index[lot.orderId] ?: orders.get(plant, lot.orderId))
            if (money) shipment else shipment.copy(unitPrice = null, serviceOnReturned = null)
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun dispatch(group: GroupId, plant: PlantId, id: UUID, dispatch: Dispatch, actor: Actor): Shipment {
        events.publishEvent(PlantChanged(plant))
        val order = orders.lock(plant, dispatch.orderId)
        val piece = if (dispatch.unit ==
            ContractUnit.piece
        ) {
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
        val withoutPiece = piece == null && order.output != null
        if (order.status != OrderStatus.released || dispatch.quantity > capacity || withoutPiece) lotConflict()
        // O material fica fixado no envio, de modo que renomear o catálogo não troca o destino das devoluções.
        val matches = piece?.let { catalog.list(group).filter { item -> item.name.equals(it.name, ignoreCase = true) } }.orEmpty()
        if (matches.size > 1) conflict("Há materiais homônimos para esta peça")
        val target = matches.singleOrNull()?.let { ReturnTarget(it.id, it.unitId) }
        lots.insert(plant, id, dispatch, target, actor)
        return Shipment.of(lots.lots(plant, id).single(), order)
    }

    /** Peças devolvidas entram no estoque do material; kits devolvidos entram como kits prontos da OS. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(group: GroupId, plant: PlantId, shipment: UUID, delivery: Delivery, actor: Actor, actorName: String): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(delivery)) return Shipment.of(lot, order)
        lot.requireAccepts(delivery)
        val kit = lot.unit == ContractUnit.kit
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
        events.publishEvent(PlantChanged(plant))
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(supplement)) return Shipment.of(lot, order)
        lot.requireAccepts(supplement)
        lots.insert(plant, shipment, supplement, actor)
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
}

/** Lotes pendentes por terceiro, publicados para o Painel. */
@Service
class PendingServiceQuery(private val lots: ExternalLotRepository, private val orders: ProductionOrders) : PendingServices {
    override fun groups(plant: PlantId): List<ServiceGroup> {
        val numbers = orders.list(plant).associate { it.id to it.number }
        return lots.pending(plant)
            .sortedWith(compareBy({ it.partner }, { it.unit.name }, { numbers[it.orderId] }, { it.shipmentId }))
            .groupBy({ it.partner to if (it.unit == ContractUnit.kit) "kit" else "peça" }) {
                PendingLot(it.shipmentId, it.lotNumber, it.orderId, numbers.getValue(it.orderId), it.quantity, it.pending)
            }
            .map { (key, rows) -> ServiceGroup(key.first, key.second, rows) }
    }
}
