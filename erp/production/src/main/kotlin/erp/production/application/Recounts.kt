package erp.production.application

import erp.access.api.OperationAudit
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderView
import erp.production.domain.KitRecount
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.notFound
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** O saldo do produto sem conta de acabados na fábrica: nenhum kit cobre a divergência. */
private val NO_KITS = KitBalance(0, 0, 0)

/** A divergência que a volta ao número vigente fecha (T2-11): a [open] ou, na repetição, a que fechou com o mesmo [reason]. */
private fun closed(earlier: List<StoredRecount>, open: StoredRecount?, reason: Reason) =
    open ?: earlier.firstOrNull { it.recount.resolution == reason.text }

/** O que a pessoa digitou numa recontagem: a conferência, a revisão que ela viu, o total contado e o motivo. */
data class RecountRequest(val receiptId: UUID, val revision: Int, val counted: Int, val reason: Reason)

/** Uma recontagem com a OS e o produto dela; [missing] são os kits que a divergência aberta ainda espera no saldo (A2-27). */
data class Correction(
    val id: UUID,
    val orderId: UUID,
    val receiptId: UUID,
    val revision: Int,
    val prior: Int,
    val counted: Int,
    val state: RecountState,
    val reason: String,
    val resolution: String?,
    val actor: String,
    val createdAt: String,
    val orderNumber: Long,
    val productName: String,
    val missing: Long,
)

/** As recontagens gravadas, com a OS, o produto e o que cada divergência ainda espera. */
@Service
class RecountQuery(private val orders: OrderService, private val recounts: RecountRepository, private val finished: FinishedStock) {
    fun history(plant: PlantId, order: UUID?, state: RecountState?, cursor: String?): Page<Correction> =
        recounts.page(plant, order, state, cursor).map { page ->
            val views = orders.views(plant, page.map { it.orderId }.toSet())
            val stock = finished.balances(plant, views.values.map { it.productId }.toSet())
            page.map { it.view(views.getValue(it.orderId), stock) }
        }

    /** Os kits que as divergências abertas da OS ainda esperam no saldo do produto, o maior; nulo sem divergência aberta. */
    fun missing(plant: PlantId, id: UUID): Long? {
        val unreserved by lazy { finished.balance(plant, orders.aggregate(plant, id).productId).unreserved }
        return recounts.page(plant, id, RecountState.PENDING, null).items.map { it.recount.missing(unreserved) }.maxOrNull()
    }
}

/** Recontagens das conferências de kits acabados. Reduções sem saldo disponível ficam retidas até a resolução. */
@Service
class RecountService(
    private val progress: OrderProgress,
    private val recounts: RecountRepository,
    private val receipts: ReceiptQuery,
    private val stock: RecountStock,
    private val external: ExternalKitBacklog,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun recount(plant: PlantId, id: UUID, key: UUID, request: RecountRequest, actor: Actor): Correction {
        val work = progress.order(plant, id, lock = true)
        val replay = recounts.find(plant, id, key)?.also {
            it.recount.requireSameRequest(request.receiptId, request.revision, request.counted, request.reason.text)
        }
        return (replay ?: record(plant, work, key, request, actor)).view(plant, work.order)
    }

    /** A recontagem nova da conferência, ou a divergência que a volta ao número vigente fechou (T2-11). */
    private fun record(plant: PlantId, work: OrderInWork, key: UUID, request: RecountRequest, actor: Actor): StoredRecount {
        val order = work.order
        val id = order.id
        val lines = stock.lines(plant, id)
        val line = line(lines, request.receiptId)
        stock.lock(plant, order)
        redo(plant, order, line, request, actor)?.let { return stored(plant, id, it.id) }
        val capacity = order.receivable(external.outstandingKits(plant, id))
        val received = lines.sumOf { it.effective.toLong() }
        val recount = KitRecount.open(
            line,
            request.revision,
            request.counted,
            request.reason.text,
            received,
            capacity,
            stock.balance(plant, order).available,
        )
        recount.requireFinished(received, receipts.finishedUnchecked(plant, work))
        recounts.insert(plant, id, key, recount, actor)
        audit(actor, ProductionOperation.KIT_RECOUNT, plant, order, recount, request.reason.text)
        stock.book(plant, work, recount)
        events.publishEvent(ReceiptRecounted(plant, id, request.receiptId, request.counted))
        return stored(plant, id, key)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun resolve(plant: PlantId, id: UUID, key: UUID, reason: Reason, actor: Actor): Correction {
        val work = progress.order(plant, id, lock = true)
        val order = work.order
        val stored = stored(plant, id, key)
        if (stored.recount.state == RecountState.PENDING) stock.lock(plant, order)
        if (!stored.recount.resolves(reason.text, stock.balance(plant, order).unreserved)) return stored.view(plant, order)
        stock.settle(plant, work, stored.recount)
        recounts.resolve(plant, id, key, reason.text, actor, RecountState.APPLIED)
        audit(actor, ProductionOperation.KIT_RECOUNT_RESOLVE, plant, order, stored.recount, reason.text)
        events.publishEvent(RecountResolved(plant, id))
        return stored(plant, id, key).view(plant, order)
    }

    /**
     * T2-11: a recontagem refeita substitui a divergência aberta da conferência ([replace]). A que volta ao número vigente só a
     * fecha e devolve a fechada, também na repetição, em que a aberta já não existe; nulo quando a recontagem segue como nova.
     */
    private fun redo(plant: PlantId, order: ProductionOrder, line: ReceiptRevision, request: RecountRequest, actor: Actor): StoredRecount? {
        val earlier = recounts.ofRevision(plant, order.id, request.receiptId, request.revision)
        val open = earlier.find { it.recount.state == RecountState.PENDING }?.also { replace(plant, order, it, request.reason, actor) }
        return closed(earlier, open, request.reason).takeIf { line.restoredBy(request.revision, request.counted) }
    }

    /**
     * A recontagem refeita substitui a divergência [open] da mesma conferência, que nunca mexeu no saldo: a retenção dela volta,
     * e o [reason] da nova fica como a resolução dela (T2-11).
     */
    private fun replace(plant: PlantId, order: ProductionOrder, open: StoredRecount, reason: Reason, actor: Actor) {
        stock.release(plant, order, open.recount)
        recounts.resolve(plant, order.id, open.id, reason.text, actor, RecountState.REPLACED)
        audit(actor, ProductionOperation.KIT_RECOUNT_REPLACE, plant, order, open.recount, reason.text)
        events.publishEvent(RecountResolved(plant, order.id))
    }

    /**
     * A correção no Histórico de acessos (T1-18): o alvo diz a OS pelo número, a conferência (o id, que a tela não mostra) e de
     * quanto para quanto ("OS 1/12->0 unidades"); o motivo ([why]) é o da [operation].
     */
    private fun audit(
        actor: Actor,
        operation: ProductionOperation,
        plant: PlantId,
        order: ProductionOrder,
        recount: KitRecount,
        why: String,
    ) {
        val change = "OS ${order.number}/${recount.prior}->${recount.counted} unidades"
        audit.record(actor, operation, "$plant/${order.id}/${recount.receiptId}/$change", why)
    }

    private fun stored(plant: PlantId, id: UUID, key: UUID) = recounts.find(plant, id, key) ?: missing()

    private fun line(lines: List<ReceiptRevision>, receipt: UUID) = lines.find { it.id == receipt } ?: missing()

    private fun StoredRecount.view(plant: PlantId, order: ProductionOrder) =
        view(order.view(), mapOf(order.productId to stock.balance(plant, order)))

    @Suppress("NOTHING_TO_INLINE")
    private inline fun missing(): Nothing = notFound("Registro ausente nesta fábrica")
}

private fun StoredRecount.view(order: OrderView, stock: Map<UUID, KitBalance>) = Correction(
    id, orderId, recount.receiptId, recount.revision, recount.prior, recount.counted,
    recount.state, recount.reason, recount.resolution, actor, createdAt,
    order.number, order.productName, recount.missing(stock.getOrDefault(order.productId, NO_KITS).unreserved),
)
