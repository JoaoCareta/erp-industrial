package erp.outsourcing.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.outsourcing.api.LotClosed
import erp.outsourcing.api.LotDispatched
import erp.outsourcing.api.LotReturned
import erp.outsourcing.api.LotSupplemented
import erp.outsourcing.api.PendingLot
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.outsourcing.domain.Closure
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.LotState
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.outsourcing.domain.kitsRoom
import erp.outsourcing.domain.lotName
import erp.production.api.ExternalKitBacklog
import erp.production.api.KitReceiving
import erp.production.api.OrderView
import erp.production.api.PartnerStep
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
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

/**
 * Filtros da lista de lotes: [search] procura OS, lote, peça ou terceiro; [partner] é o terceiro inteiro, em qualquer grafia;
 * [states] são as situações aceitas, e nulo não filtra.
 */
data class LotQuery(val search: String?, val partner: String?, val period: LotPeriod, val states: List<LotState>? = null)

/** O preço unitário e o serviço reconhecido revelam um ao outro pela quantidade: aparecem juntos ou nenhum aparece. */
internal fun RecordScope.showsServicePrices() = shows(Permission.OUTSOURCING_COSTS, Permission.OUTSOURCING_PRICES)

interface ExternalLotRepository {
    /** Lotes da fábrica, do envio mais recente para o mais antigo; com [id], somente aquele lote. */
    fun lots(plant: PlantId, id: UUID? = null): List<ExternalLot>

    /** Lotes da [query], do envio mais recente para o mais antigo; [spellings] são as grafias do terceiro dela. */
    fun page(plant: PlantId, query: LotQuery, spellings: List<String>?, cursor: String?): Page<ExternalLot>

    /** Totais de todos os lotes por unidade de contrato, para o resumo que a página não cobre. */
    fun summary(plant: PlantId): List<LotSummary>

    /** O nome de quem registrou cada lote dos [ids]; o sem conta conhecida fica fora. */
    fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String>

    fun orderOf(plant: PlantId, shipment: UUID): UUID?

    fun pendingKits(plant: PlantId, order: UUID): Long

    fun returnedKits(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long>

    /**
     * As etapas feitas por terceiros em cada uma das [orders] (R1-07): mandadas, devolvidas e perdidas por peça e etapa, e as
     * remessas por kit na peça -1 (T2-09).
     */
    fun partnerSteps(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<PartnerStep>>

    fun pending(plant: PlantId): List<PendingBalance>

    fun insert(plant: PlantId, id: UUID, dispatch: Dispatch, label: LotLabel, actor: Actor)

    fun insert(plant: PlantId, shipment: UUID, delivery: Delivery, movement: UUID?, kitOrder: UUID?, actor: Actor)

    /** O encerramento com a perda, com o autor (Terceiro dia, Q1-11): uma linha só de inclusão por lote. */
    fun insert(plant: PlantId, shipment: UUID, closure: Closure, actor: Actor)

    fun release(plant: PlantId, shipment: UUID, on: LocalDate, event: UUID)

    fun insert(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor)
}

/**
 * [registered]: a peça da OS está ligada a uma peça cadastrada; sem vínculo, não vai a terceiros. [steps]: as etapas da peça na
 * OS, uma das quais o terceiro faz (R1-07).
 */
data class DispatchPiece(val name: String, val registered: Boolean, val steps: List<String>)

/**
 * [kits]: a OS produz kits; a de produto intermediário não, e só manda peças a terceiros (Dia na fábrica, A1-42). [productSteps]: as etapas do
 * produto na OS, uma das quais, ou todas, o terceiro faz (achado 9 do manual).
 */
data class DispatchOrder(
    val id: UUID,
    val number: Long,
    val productName: String,
    val pieces: List<DispatchPiece>,
    val kits: Boolean,
    val productSteps: List<String>,
)

/** OS e nome da peça (ou do produto do kit) gravados no envio: a busca da lista não lê as tabelas da produção. */
data class LotLabel(val orderNumber: Long, val name: String)

/** Totais de uma unidade de contrato (kit ou peça) somando todos os lotes da fábrica. */
data class LotSummary(val contractUnit: String, val lots: Long, val planned: Long, val delivered: Long, val pending: Long, val lost: Long)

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
    val unitPrice: Money?,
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
    val state: LotState,
    /** Quem mandou o lote, só nas consultas e para quem vê os nomes. */
    val actorName: String? = null,
) {
    companion object {
        fun of(lot: ExternalLot, order: OrderView) = with(lot) {
            val name = lotName(order, unit, pieceIndex, stepIndex)
            Shipment(
                id = id,
                orderId = orderId,
                pieceIndex = pieceIndex,
                piece = name,
                number = order.number,
                partner = partner,
                date = date,
                quantity = quantity,
                unitPrice = unitPrice,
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
                state = state,
            )
        }
    }
}

/** Envio de peças ou kits a terceiros, devoluções, perdas, complementos e encerramento com a perda, sempre sob o bloqueio da OS. */
@Service
class OutsourcingService(
    private val lots: ExternalLotRepository,
    private val partners: PartnerRepository,
    private val orders: ProductionOrders,
    private val stock: MaterialStock,
    private val receipts: KitReceiving,
    private val events: ApplicationEventPublisher,
) {
    fun choices(plant: PlantId): List<DispatchOrder> = orders.released(plant).map { order ->
        val pieces = order.pieces.map { piece -> DispatchPiece(piece.name, piece.partId != null, piece.steps.map { it.name }) }
        val kits = order.output == null
        DispatchOrder(order.id, order.number, order.productName, pieces, kits, order.productSteps.map { it.name }.takeIf { kits }.orEmpty())
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(plant: PlantId, scope: RecordScope, query: LotQuery, cursor: String?, people: Boolean): Page<Shipment> {
        val spellings = query.partner?.let { partners.partners(plant).spellings(it) }
        val page = lots.page(plant, query, spellings, cursor)
        val index = orders.views(plant, page.items.map { it.orderId }.toSet())
        return page.map { rows -> projected(plant, scope, people, rows.map { Shipment.of(it, index.getValue(it.orderId)) }) }
    }

    /** Um lote pelo id: um link pode apontar para fora da página consultada. */
    fun shipment(plant: PlantId, scope: RecordScope, id: UUID, people: Boolean): Shipment {
        val lot = lots.lots(plant, id).singleOrNull() ?: notFound("Lote não encontrado")
        return projected(plant, scope, people, listOf(Shipment.of(lot, orders.get(plant, lot.orderId)))).single()
    }

    /** Pelo [scope], os lotes com ou sem o preço do serviço; com [people], cada um diz quem o mandou (achado 18 do manual). */
    private fun projected(plant: PlantId, scope: RecordScope, people: Boolean, page: List<Shipment>): List<Shipment> {
        val authors = if (people) lots.authors(plant, page.map { it.id }) else emptyMap()
        val priced = if (scope.showsServicePrices()) page else page.map { it.copy(unitPrice = null, serviceOnReturned = null) }
        return priced.map { it.copy(actorName = authors[it.id]) }
    }

    fun summary(plant: PlantId): List<LotSummary> = lots.summary(plant)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun dispatch(plant: PlantId, id: UUID, request: Dispatch, actor: Actor): Shipment {
        val order = orders.lock(plant, request.orderId)
        val dispatch = request.placed(order)
        val piece = dispatch.piece(order)
        dispatch.step(order)
        lots.lots(plant, id).singleOrNull()?.let {
            it.requireSameAs(dispatch)
            return Shipment.of(it, order)
        }
        dispatch.requireFits(order) { capacity(plant, order, dispatch) }
        piece?.let { ReturnTarget.requireRegistered(it.name, it.partId) }
        lots.insert(plant, id, dispatch, LotLabel(order.number, dispatch.name(order)), actor)
        events.publishEvent(LotDispatched(plant, id, dispatch.orderId, dispatch.quantity))
        return Shipment.of(lots.lots(plant, id).single(), order)
    }

    /**
     * O que a OS ainda pode mandar: em kits, os a receber menos os que estão com terceiros, sem os que a 1ª etapa do roteiro do
     * produto já tomou nem os que já foram ([ProductionOrders.waitingAt]); por peça, as que esperam na etapa
     * feita pelo terceiro, contadas pela Produção já sem as que estão com eles nela (R1-07).
     */
    private fun capacity(plant: PlantId, order: OrderView, dispatch: Dispatch): Long {
        val waiting = orders.waitingAt(plant, order.id, dispatch.pieceIndex, dispatch.stepIndex)
        if (dispatch.stepIndex != null) return waiting
        return minOf(waiting, kitsRoom(receipts.balance(plant, order).remaining.toLong(), lots.pendingKits(plant, order.id)))
    }

    /**
     * As devolvidas de uma etapa contam como concluídas nela (a Produção as lê de [OutsourcedKits], R1-07);
     * a caixa das unidades que elas completam sai na devolução ([KitReceiving.returnPieces]);
     * o lote antigo devolve ao material fixado no envio. Kits de que o terceiro fez todas as etapas entram como kits prontos da OS.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(group: GroupId, plant: PlantId, shipment: UUID, delivery: Delivery, actor: Actor, actorName: String): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(delivery)) return Shipment.of(lot, order)
        lot.requireAccepts(delivery)
        val movement = stocked(group, plant, lot.stocking(delivery), delivery.returned, actor)
        val receipt = received(plant, lot.orderId, lot.kitsIn(delivery), actor, actorName)
        returnPieces(group, plant, lot.orderId, lot.piecesIn(delivery), delivery.id, actor)
        lots.insert(plant, shipment, delivery.copy(kitReceiptId = receipt), movement, lot.orderId.takeIf { receipt != null }, actor)
        receipts.loseExternal(plant, lot.orderId, lot.kitsLostIn(delivery))
        lot.completionOn(delivery)?.let { lots.release(plant, shipment, it, delivery.id) }
        events.publishEvent(LotReturned(plant, shipment, delivery.returned, delivery.lost))
        return Shipment.of(lots.lots(plant, shipment).single(), order)
    }

    private fun stocked(group: GroupId, plant: PlantId, target: ReturnTarget?, pieces: Int, actor: Actor): UUID? = target?.let {
        val quantity = Quantity.of(pieces.toBigDecimal())
        UUID.randomUUID().also { movement -> stock.receive(group, plant, it.material, movement, actor, quantity, it.unit) }
    }

    private fun received(plant: PlantId, order: UUID, kits: Int?, actor: Actor, actorName: String): UUID? = kits?.let {
        UUID.randomUUID().also { receipt -> receipts.receiveExternal(plant, order, receipt, it, actor, actorName) }
    }

    private fun returnPieces(group: GroupId, plant: PlantId, order: UUID, pieces: PartnerStep?, delivery: UUID, actor: Actor) {
        pieces?.let { receipts.returnPieces(group, plant, order, it, delivery, actor) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun supplement(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasRecorded(supplement)) return Shipment.of(lot, order)
        lot.requireAccepts(supplement, order) { orders.waitingAt(plant, order.id, lot.pieceIndex, it) }
        lots.insert(plant, shipment, supplement, actor)
        events.publishEvent(LotSupplemented(plant, shipment, supplement.quantity))
        return Shipment.of(lots.lots(plant, shipment).single(), order)
    }

    /**
     * Encerra o lote com a perda (Terceiro dia, Q1-11): grava o encerramento com o autor e libera o lote em [today], como a
     * conclusão normal, pelas peças devolvidas. A repetição do mesmo comando devolve o lote como ficou, sem publicar de novo.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun close(plant: PlantId, shipment: UUID, event: UUID, today: LocalDate, actor: Actor): Shipment {
        val (lot, order) = locked(plant, shipment)
        if (lot.hasClosed(event)) return Shipment.of(lot, order)
        val closure = lot.closeWithLoss(today, event)
        lots.insert(plant, shipment, closure, actor)
        lots.release(plant, shipment, closure.on, closure.lastReturn)
        events.publishEvent(LotClosed(plant, shipment, lot.delivered))
        return Shipment.of(lots.lots(plant, shipment).single(), order)
    }

    private fun locked(plant: PlantId, shipment: UUID): Pair<ExternalLot, OrderView> {
        val orderId = lots.orderOf(plant, shipment) ?: notFound("Remessa ausente nesta fábrica")
        val order = orders.lock(plant, orderId)
        return lots.lots(plant, shipment).single() to order
    }
}

/**
 * Kits ainda com terceiros, que a Produção reserva antes de aceitar conferências internas, e as etapas que eles fazem (R1-07),
 * que o roteiro da OS conta. Não lê as OS, para não formar ciclo.
 */
@Service
class OutsourcedKits(private val lots: ExternalLotRepository) : ExternalKitBacklog {
    override fun outstandingKits(plant: PlantId, order: UUID): Long = lots.pendingKits(plant, order)

    override fun returnedKits(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long> = lots.returnedKits(plant, orders)

    override fun partnerSteps(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<PartnerStep>> = lots.partnerSteps(plant, orders)
}

/** Lotes pendentes por terceiro, publicados para o Painel. */
@Service
class PendingServiceQuery(private val lots: ExternalLotRepository, private val orders: ProductionOrders) : PendingServices {
    override fun groups(plant: PlantId): List<ServiceGroup> {
        val pending = lots.pending(plant)
        val numbers = orders.numbers(plant, pending.map { it.orderId }.toSet())
        return pending
            .sortedWith(compareBy({ it.partner }, { it.unit.key }, { numbers[it.orderId] }, { it.shipmentId }))
            .groupBy({ it.partner to Shown.ContractUnit(kit = it.unit == ContractUnit.KIT) }) {
                PendingLot(it.shipmentId, it.lotNumber, it.orderId, numbers.getValue(it.orderId), it.quantity, it.pending)
            }
            .map { (key, rows) -> ServiceGroup(key.first, key.second, rows) }
    }
}
