package erp.production.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.ExternalKitBacklog
import erp.production.api.FinishedBalance
import erp.production.api.KitReceiving
import erp.production.api.KitsReceived
import erp.production.api.OrderView
import erp.production.api.ReceiptRecounted
import erp.production.api.RecountResolved
import erp.production.api.StageReport
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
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

/** Conferência física: kits acabados entram no estoque de acabados e intermediários entram no razão de materiais. */
@Service
class ReceiptService(
    private val orders: OrderService,
    private val receipts: KitReceiptRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val intermediates: IntermediateReceipts,
    private val reports: StageReports,
    private val events: ApplicationEventPublisher,
) : KitReceiving {
    override fun balance(plant: PlantId, order: OrderView): FinishedBalance = kits(plant, order, 0)

    /** O saldo da OS de kits, sem os [lost] no roteiro do produto no que falta conferir (R2-02). */
    private fun kits(plant: PlantId, order: OrderView, lost: Int): FinishedBalance {
        val received = receipts.received(plant, order.id)
        val stock = Quantity.of(finished.balance(plant, order.productId).available.toBigDecimal())
        return ReceiptPolicy.balance(order.quantity, received, stock, lost)
    }

    private fun balance(plant: PlantId, order: ProductionOrder, reported: List<StageReport>) =
        order.output?.let { intermediates.balance(plant, order, it, reported) }
            ?: kits(plant, order.view(), ReceiptPolicy.lostKits(order, reported))

    /**
     * Para o total que o roteiro terminar, o que sobra depois da conferência desta OS: nos kits, sem os que voltaram de terceiros
     * e com os montados pela separação ([ReceiptPolicy.unchecked]); no intermediário, as aprovadas e as perdidas.
     */
    fun unchecked(plant: PlantId, order: ProductionOrder): (Long) -> Long {
        if (order.producesIntermediate) {
            val entries = intermediates.checks(plant, order)
            return { ReceiptPolicy.unchecked(entries, it) }
        }
        val received = receipts.received(plant, order.id)
        val returned = returned(plant, order.id)
        val separations = assembly.forOrder(plant, order.id)
        return { ReceiptPolicy.unchecked(order, received, returned, separations, it) }
    }

    /** Os kits que terceiros já devolveram prontos à OS [order]. */
    private fun returned(plant: PlantId, order: UUID): Long = external.returnedKits(plant, listOf(order)).getOrDefault(order, 0L)

    /** A OS com as etapas feitas por terceiros (R1-07): as devolvidas na última etapa terminam kits e unidades. */
    private fun routed(plant: PlantId, id: UUID, lock: Boolean = false) = external.routed(plant, orders.aggregate(plant, id, lock))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun current(plant: PlantId, id: UUID): ReceiptTotals {
        val order = routed(plant, id)
        val reported = reports.forOrder(plant, order.id)
        return ReceiptTotals(balance(plant, order, reported), RoutingProgress.finished(order, reported))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receiveExternal(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) =
        receiveKits(plant, routed(plant, order, lock = true), request, quantity, actor, actorName, external = true)

    /** A ficha fixada na OS define o destino da conferência. Apenas unidades aprovadas entram no estoque. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(plant: PlantId, id: UUID, request: UUID, quantity: Int, lost: Int, actor: Actor, actorName: String): ReceiptTotals {
        val order = routed(plant, id, lock = true)
        val recorded = reports.forOrder(plant, order.id)
        val produced = RoutingProgress.finished(order, recorded)
        val output = order.output
        if (output == null) {
            ReceiptPolicy.requireKitEntry(quantity, lost)
            return ReceiptTotals(receiveKits(plant, order, request, quantity, actor, actorName, external = false, recorded), produced)
        }
        intermediates.receive(plant, order, output, IntermediateEntry(request, quantity, lost), recorded, actor, actorName)
        return ReceiptTotals(balance(plant, order, recorded), produced)
    }

    /** Linhas conferidas da OS, com quando e quem conferiu; o autor segue a regra de pessoas de [ReceiptLine.shown]. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> {
        if (orders.aggregate(plant, id).producesIntermediate) return intermediates.lines(plant, id, scope)
        return receipts.lines(plant, id).map {
            ReceiptLine(it.id, it.quantity, it.effective, it.revision, 0, ReceiptLine.shown(it.actor, scope), it.receivedAt)
        }
    }

    /** Entradas internas e entregas externas de kits compartilham o mesmo limite e bloqueio da OS. */
    private fun receiveKits(
        plant: PlantId,
        order: ProductionOrder,
        request: UUID,
        quantity: Int,
        actor: Actor,
        actorName: String,
        external: Boolean,
        reported: List<StageReport> = reports.forOrder(plant, order.id),
    ): FinishedBalance {
        val current = balance(plant, order.view())
        val previous = receipts.quantityOf(plant, order.id, request)
        val accepted = ReceiptPolicy.acceptsKits(
            order,
            quantity,
            previous,
            current.remaining,
            { this.external.outstandingKits(plant, order.id) },
            external,
        ) {
            ReceiptPolicy.unchecked(
                order,
                current.received,
                returned(plant, order.id),
                assembly.forOrder(plant, order.id),
                RoutingProgress.finished(order, reported),
            )
        }
        if (!accepted) return balance(plant, order, reported)
        receipts.insert(plant, order.id, request, quantity, actor, actorName)
        val separated = SeparatedKits.checkable(assembly.separated(plant, order), reported, quantity)
        assembly.receive(plant, order.id, request, quantity, separated)
        finished.receive(plant, order.productId, quantity)
        if (!external) events.publishEvent(KitsReceived(plant, order.id, quantity, 0))
        return balance(plant, order, reported)
    }
}

/** O saldo da conferência com o que o roteiro da OS terminou ([produced]): a OS encerrada separa dele o não produzido (R2-09). */
data class ReceiptTotals(val balance: FinishedBalance, val produced: Long)

data class ReceiptLine(
    val id: UUID,
    val quantity: Int,
    val effective: Int,
    val revision: Int,
    val lost: Int = 0,
    val actor: String? = null,
    val receivedAt: String? = null,
) {
    companion object {
        /** O autor de cada conferência aparece só para quem vê o campo de pessoas das OS. */
        fun shown(name: String?, scope: RecordScope) = name.takeIf { scope.allowsField(Permission.ORDERS_PEOPLE) }
    }
}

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
        val order = orders.aggregate(plant, id, lock = true)
        recounts.find(plant, id, key)?.let {
            it.recount.requireSameRequest(request.receiptId, request.revision, request.counted, request.reason.text)
            return it.view(plant, order)
        }
        val lines = receipts.lines(plant, id)
        val line = line(lines, request.receiptId)
        val capacity = order.receivable(external.outstandingKits(plant, id))
        finished.lock(plant, order.productId)
        val recount = KitRecount.open(
            line,
            request.revision,
            request.counted,
            request.reason.text,
            lines.sumOf { it.effective.toLong() },
            capacity,
            finished.balance(plant, order.productId).available,
        )
        recounts.insert(plant, id, key, recount, actor)
        book(plant, order, recount)
        events.publishEvent(ReceiptRecounted(plant, id, request.receiptId, request.counted))
        return stored(plant, id, key).view(plant, order)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun resolve(plant: PlantId, id: UUID, key: UUID, reason: Reason, actor: Actor): Correction {
        val order = orders.aggregate(plant, id, lock = true)
        val stored = stored(plant, id, key)
        if (stored.recount.state == RecountState.PENDING) finished.lock(plant, order.productId)
        val stock = finished.balance(plant, order.productId)
        if (!stored.recount.resolves(reason.text, stock.unreserved)) return stored.view(plant, order)
        finished.settle(plant, order.productId, stored.recount.removed())
        revise(plant, order, stored.recount)
        recounts.resolve(plant, id, key, reason.text, actor)
        events.publishEvent(RecountResolved(plant, id))
        return stored(plant, id, key).view(plant, order)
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
