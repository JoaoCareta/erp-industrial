package erp.production.application

import erp.access.api.RecordScope
import erp.engineering.api.MaterialReference
import erp.production.api.ExternalKitBacklog
import erp.production.api.FinishedBalance
import erp.production.api.InternalCostGate
import erp.production.api.KitReceiving
import erp.production.api.KitsReceived
import erp.production.api.OrderView
import erp.production.api.ReceiptRecounted
import erp.production.api.RecountResolved
import erp.production.domain.IntermediateCheck
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RecountState
import erp.production.domain.recountConflict
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.ensure
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import erp.stock.api.InternalProductionStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Conferência física: kits acabados entram no estoque de acabados e intermediários entram no razão de materiais. */
@Service
class ReceiptService(
    private val orders: OrderService,
    private val receipts: KitReceiptRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val internal: InternalProductionStock,
    private val costs: InternalCostGate,
    private val external: ExternalKitBacklog,
    private val events: ApplicationEventPublisher,
) : KitReceiving {
    override fun balance(plant: PlantId, order: OrderView): FinishedBalance {
        val received = receipts.received(plant, order.id)
        return FinishedBalance(received, order.quantity - received, finished.balance(plant, order.productId).available.toBigDecimal())
    }

    private fun balance(plant: PlantId, order: ProductionOrder): FinishedBalance {
        val output = order.output ?: return balance(plant, order.view())
        val entries = internal.receipts(plant, order.id)
        val received = entries.sumOf { it.quantity }
        val lost = entries.sumOf { it.lost }
        return FinishedBalance(received, order.quantity - received - lost, internal.available(plant, output.materialId), lost)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun current(plant: PlantId, id: UUID): FinishedBalance = balance(plant, orders.aggregate(plant, id))

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receiveExternal(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) =
        receiveKits(plant, orders.aggregate(plant, order, lock = true), request, quantity, actor, actorName, external = true)

    /** A ficha fixada na OS define o destino da conferência. Apenas unidades aprovadas entram no estoque. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(plant: PlantId, id: UUID, request: UUID, quantity: Int, lost: Int, actor: Actor, actorName: String): FinishedBalance {
        val order = orders.aggregate(plant, id, lock = true)
        val output = order.output
        if (output == null) {
            ensure(lost == 0) { "Perdas nesta conferência exigem um intermediário na ficha" }
            ensure(quantity >= 1) { "Informe um número inteiro a partir de 1" }
            return receiveKits(plant, order, request, quantity, actor, actorName, external = false)
        }
        val entries = internal.receipts(plant, id).map { IntermediateCheck(it.id, it.quantity, it.lost) }
        if (!ReceiptPolicy.acceptsIntermediate(order, request, quantity, lost, entries)) return balance(plant, order)
        costs.requireEstimate(plant, id)
        val material = MaterialReference(output.materialId, output.materialCode, output.materialName, output.unitId, output.unitCode)
        internal.receive(plant, id, request, material, quantity, lost, actor, actorName)
        events.publishEvent(KitsReceived(plant, id, quantity, lost))
        return balance(plant, order)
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
        )
        if (!accepted) return current
        receipts.insert(plant, order.id, request, quantity, actor, actorName)
        assembly.receive(plant, order.id, request, quantity)
        finished.receive(plant, order.productId, quantity)
        if (!external) events.publishEvent(KitsReceived(plant, order.id, quantity, 0))
        return balance(plant, order.view())
    }
}

data class ReceiptLine(
    val id: UUID,
    val quantity: Int,
    val effective: Int,
    val revision: Int,
    val lost: Int = 0,
    val actor: String? = null,
    val receivedAt: String? = null,
)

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
)

/** Recontagens das conferências de kits acabados. Reduções sem saldo disponível ficam retidas até a resolução. */
@Service
class RecountService(
    private val orders: OrderService,
    private val receipts: KitReceiptRepository,
    private val recounts: RecountRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val internal: InternalProductionStock,
    private val external: ExternalKitBacklog,
    private val events: ApplicationEventPublisher,
) {
    /** O autor de cada conferência de intermediário aparece só para quem vê o campo de pessoas das OS. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> {
        if (orders.aggregate(plant, id).producesIntermediate) {
            val people = scope.allowsField("orders.data.people")
            return internal.receipts(plant, id).map {
                ReceiptLine(it.id, it.quantity, it.quantity, 0, it.lost, it.actor.takeIf { people }, it.receivedAt)
            }
        }
        return receipts.lines(plant, id).map { ReceiptLine(it.id, it.quantity, it.effective, it.revision) }
    }

    fun history(plant: PlantId): List<Correction> = recounts.all(plant).map { it.view() }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun recount(plant: PlantId, id: UUID, key: UUID, receipt: UUID, revision: Int, counted: Int, reason: Reason, actor: Actor): Correction {
        val order = orders.aggregate(plant, id, lock = true)
        recounts.find(plant, id, key)?.let {
            it.recount.requireSameRequest(receipt, revision, counted, reason.text)
            return it.view()
        }
        val lines = receipts.lines(plant, id)
        val line = lines.find { it.id == receipt } ?: missing()
        val capacity = order.quantity - external.outstandingKits(plant, id)
        finished.lock(plant, order.productId)
        val recount = KitRecount.open(
            line,
            revision,
            counted,
            reason.text,
            lines.sumOf { it.effective.toLong() },
            capacity,
            finished.balance(plant, order.productId).available,
        )
        recounts.insert(plant, id, key, recount, actor)
        events.publishEvent(ReceiptRecounted(plant, id, receipt, counted))
        if (recount.state == RecountState.pending) {
            finished.adjust(plant, order.productId, 0, -recount.delta)
        } else {
            apply(plant, order, recount, holdChange = 0)
        }
        return recounts.find(plant, id, key)?.view() ?: recountConflict()
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun resolve(plant: PlantId, id: UUID, key: UUID, reason: Reason, actor: Actor): Correction {
        val order = orders.aggregate(plant, id, lock = true)
        val stored = recounts.find(plant, id, key) ?: missing()
        if (stored.recount.state == RecountState.pending) finished.lock(plant, order.productId)
        val stock = finished.balance(plant, order.productId)
        if (!stored.recount.resolves(reason.text, stock.physical - stock.reserved)) return stored.view()
        apply(plant, order, stored.recount, holdChange = stored.recount.delta)
        recounts.resolve(plant, id, key, reason.text, actor)
        events.publishEvent(RecountResolved(plant, id))
        return recounts.find(plant, id, key)?.view() ?: missing()
    }

    private fun apply(plant: PlantId, order: ProductionOrder, recount: KitRecount, holdChange: Int) {
        finished.adjust(plant, order.productId, recount.delta, holdChange)
        assembly.receive(plant, order.id, recount.receiptId, recount.counted, recount.delta)
        receipts.revise(plant, order.id, recount.receiptId, recount.counted)
    }

    private fun StoredRecount.view() = Correction(
        id, orderId, recount.receiptId, recount.revision, recount.prior, recount.counted,
        recount.state, recount.reason, recount.resolution, actor, createdAt,
    )

    private fun missing(): Nothing = notFound("Registro ausente nesta fábrica")
}
