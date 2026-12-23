package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderView
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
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

/** Recontagens das conferências de kits acabados. Reduções sem saldo disponível ficam retidas até a resolução. */
@Service
class RecountService(
    private val orders: OrderService,
    private val receipts: KitReceiptRepository,
    private val recounts: RecountRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val reports: StageReports,
    private val checks: ReceiptService,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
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

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun recount(plant: PlantId, id: UUID, key: UUID, request: RecountRequest, actor: Actor): Correction {
        val order = external.routed(plant, orders.aggregate(plant, id, lock = true))
        val replay = recounts.find(plant, id, key)?.also {
            it.recount.requireSameRequest(request.receiptId, request.revision, request.counted, request.reason.text)
        }
        return (replay ?: record(plant, order, key, request, actor)).view(plant, order)
    }

    /** A recontagem nova da conferência, ou a divergência que a volta ao número vigente fechou (T2-11). */
    private fun record(plant: PlantId, order: ProductionOrder, key: UUID, request: RecountRequest, actor: Actor): StoredRecount {
        val id = order.id
        val lines = receipts.lines(plant, id)
        val line = line(lines, request.receiptId)
        finished.lock(plant, order.productId)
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
            finished.balance(plant, order.productId).available,
        )
        recount.requireFinished(received, checks.unchecked(plant, order)(RoutingProgress.finished(order, reports.forOrder(plant, id))))
        recounts.insert(plant, id, key, recount, actor)
        audit(actor, AuditedOperation.KIT_RECOUNT, plant, order, recount, request.reason.text)
        book(plant, order, recount)
        events.publishEvent(ReceiptRecounted(plant, id, request.receiptId, request.counted))
        return stored(plant, id, key)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun resolve(plant: PlantId, id: UUID, key: UUID, reason: Reason, actor: Actor): Correction {
        val order = external.routed(plant, orders.aggregate(plant, id, lock = true))
        val stored = stored(plant, id, key)
        if (stored.recount.state == RecountState.PENDING) finished.lock(plant, order.productId)
        val stock = finished.balance(plant, order.productId)
        if (!stored.recount.resolves(reason.text, stock.unreserved)) return stored.view(plant, order)
        finished.settle(plant, order.productId, stored.recount.removed())
        revise(plant, order, stored.recount)
        recounts.resolve(plant, id, key, reason.text, actor, RecountState.APPLIED)
        audit(actor, AuditedOperation.KIT_RECOUNT_RESOLVE, plant, order, stored.recount, reason.text)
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
        finished.hold(plant, order.productId, -open.recount.removed())
        recounts.resolve(plant, order.id, open.id, reason.text, actor, RecountState.REPLACED)
        audit(actor, AuditedOperation.KIT_RECOUNT_REPLACE, plant, order, open.recount, reason.text)
        events.publishEvent(RecountResolved(plant, order.id))
    }

    /**
     * A correção no Histórico de acessos (T1-18): o alvo diz a OS pelo número, a conferência (o id, que a tela não mostra) e de
     * quanto para quanto ("OS 1/12->0 unidades"); o motivo ([why]) é o da [operation].
     */
    private fun audit(actor: Actor, operation: AuditedOperation, plant: PlantId, order: ProductionOrder, recount: KitRecount, why: String) {
        val change = "OS ${order.number}/${recount.prior}->${recount.counted} unidades"
        audit.record(actor, operation, "$plant/${order.id}/${recount.receiptId}/$change", why)
    }

    private fun stored(plant: PlantId, id: UUID, key: UUID) = recounts.find(plant, id, key) ?: missing()

    private fun line(lines: List<ReceiptRevision>, receipt: UUID) = lines.find { it.id == receipt } ?: missing()

    /** A redução que o disponível não absorve fica retida até a resolução; o resto se aplica de imediato. */
    private fun book(plant: PlantId, order: ProductionOrder, recount: KitRecount) {
        if (recount.state == RecountState.PENDING) return finished.hold(plant, order.productId, recount.removed())
        val product = order.productId
        if (recount.adds()) finished.receive(plant, product, recount.delta) else finished.withdraw(plant, product, recount.removed())
        revise(plant, order, recount)
    }

    /** O acréscimo da recontagem só vai às separações com os kits delas que já passaram pela 1ª etapa do produto (R2-07). */
    private fun revise(plant: PlantId, order: ProductionOrder, recount: KitRecount) {
        val separated = SeparatedKits.checkable(assembly.separated(plant, order), reports.forOrder(plant, order.id), recount.delta)
        assembly.receive(plant, order.id, recount.receiptId, recount.counted, separated)
        receipts.revise(plant, order.id, recount.receiptId, recount.counted)
    }

    private fun StoredRecount.view(plant: PlantId, order: ProductionOrder) =
        view(order.view(), mapOf(order.productId to finished.balance(plant, order.productId)))

    private fun StoredRecount.view(order: OrderView, stock: Map<UUID, KitBalance>) = Correction(
        id, orderId, recount.receiptId, recount.revision, recount.prior, recount.counted,
        recount.state, recount.reason, recount.resolution, actor, createdAt,
        order.number, order.productName, recount.missing(stock.getOrDefault(order.productId, NO_KITS).unreserved),
    )

    @Suppress("NOTHING_TO_INLINE")
    private inline fun missing(): Nothing = notFound("Registro ausente nesta fábrica")
}
