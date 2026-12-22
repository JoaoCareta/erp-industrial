package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.ExternalKitBacklog
import erp.production.api.FinishedBalance
import erp.production.api.KitReceiving
import erp.production.api.OrderView
import erp.production.api.StageReport
import erp.production.domain.KitCheck
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.toReceive
import erp.production.domain.withFinishedLoss
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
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
    private val external: ExternalKitBacklog,
    private val intermediates: IntermediateReceipts,
    private val reports: StageReports,
    private val events: ApplicationEventPublisher,
    private val route: SeparatedKitRoute,
    private val audit: OperationAudit,
) : KitReceiving {
    override fun balance(plant: PlantId, order: OrderView): FinishedBalance = ReceiptPolicy.balance(
        order.quantity,
        receipts.received(plant, order.id),
        finished.free(plant, order.productId),
        0,
    )

    /**
     * O saldo da OS de kits, sem os perdidos no roteiro do produto (R2-02), depois dele (A1) nem no terceiro no que falta
     * conferir.
     */
    private fun kits(plant: PlantId, order: ProductionOrder, reported: List<StageReport>) = ReceiptPolicy.balance(
        order.quantity,
        receipts.received(plant, order.id),
        finished.free(plant, order.productId),
        ReceiptPolicy.routeLost(order, reported),
        order.finishedLost + ReceiptPolicy.partnerLost(order),
    )

    private fun balance(plant: PlantId, order: ProductionOrder, reported: List<StageReport>) =
        order.output?.let { intermediates.balance(plant, order, it, reported) }
            ?: kits(plant, order, reported)

    /**
     * Para o total que o roteiro terminar, o que sobra depois da conferência desta OS: nos kits, sem os que voltaram de terceiros
     * e com os montados pela separação, sem os perdidos depois do roteiro ([ReceiptPolicy.unchecked]); no intermediário, as
     * aprovadas e as perdidas.
     */
    fun unchecked(plant: PlantId, order: ProductionOrder): (Long) -> Long {
        if (order.producesIntermediate) {
            val entries = intermediates.checks(plant, order)
            return { ReceiptPolicy.unchecked(entries, it) }
        }
        val received = receipts.received(plant, order.id)
        val returned = external.returned(plant, order.id)
        val separations = assembly.forOrder(plant, order.id)
        val lost = withLoss(plant, order)
        return { ReceiptPolicy.unchecked(lost, received, returned, separations, it) }
    }

    /** A [order] com as unidades perdidas depois do roteiro do produto (A1), lidas só quando ela tem esse roteiro. */
    private fun withLoss(plant: PlantId, order: ProductionOrder) = order.withFinishedLoss { receipts.finishedLost(plant, order.id) }

    /**
     * A OS com as etapas feitas por terceiros (R1-07), em que as devolvidas na última etapa terminam kits e unidades, e com a
     * perda depois do roteiro ([withLoss]).
     */
    private fun routed(plant: PlantId, id: UUID, lock: Boolean = false) =
        withLoss(plant, external.routed(plant, orders.aggregate(plant, id, lock)))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun current(plant: PlantId, id: UUID): ReceiptTotals {
        val order = routed(plant, id)
        return totals(plant, order, reports.forOrder(plant, order.id))
    }

    /**
     * O saldo da conferência, o que já ficou pronto e, nos kits, o que a conferência interna aceita agora (T2-12). Os kits prontos
     * são os recebidos, também os do terceiro, os perdidos depois do roteiro e os que ninguém conferiu.
     */
    private fun totals(plant: PlantId, order: ProductionOrder, reported: List<StageReport>): ReceiptTotals {
        val balance = balance(plant, order, reported)
        val produced = RoutingProgress.finished(order, reported)
        if (order.producesIntermediate) return ReceiptTotals(balance, produced, balance.remaining.toLong())
        val separations = assembly.forOrder(plant, order.id)
        val toReceive = order.toReceive(balance.received)
        val unchecked = ReceiptPolicy.unchecked(order, balance.received, external.returned(plant, order.id), separations, produced)
            .coerceIn(0, toReceive.toLong())
        val checkable = ReceiptPolicy.checkable(toReceive, external.outstandingKits(plant, order.id), unchecked)
        return ReceiptTotals(
            ReceiptPolicy.withMade(balance, order.awayKits, unchecked),
            balance.received + order.finishedLost + unchecked,
            checkable,
            order.finishedLost,
            order.finishedLossAllowed,
            ReceiptPolicy.partnerLost(order),
        )
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receiveExternal(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) =
        receiveKits(plant, routed(plant, order, lock = true), request, KitCheck(quantity), actor, actorName, external = true)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun loseExternal(plant: PlantId, order: UUID, lost: Int) {
        if (lost == 0) return
        route.lose(plant, assembly.separated(plant, routed(plant, order, lock = true)), reports.forOrder(plant, order))
    }

    /**
     * A ficha fixada na OS define o destino da conferência. Apenas unidades aprovadas entram no estoque. Na OS de unidades com
     * roteiro do produto, a conferência também aponta as perdidas depois dele (A1).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(plant: PlantId, id: UUID, request: UUID, quantity: Int, lost: Int, actor: Actor, actorName: String): ReceiptTotals {
        val order = routed(plant, id, lock = true)
        val recorded = reports.forOrder(plant, order.id)
        val output = order.output
        if (output == null) {
            ReceiptPolicy.requireKitEntry(quantity, lost, order.finishedLossAllowed)
            receiveKits(plant, order, request, KitCheck(quantity, lost), actor, actorName, external = false)
        } else {
            intermediates.receive(plant, order, output, IntermediateEntry(request, quantity, lost), recorded, actor, actorName)
        }
        return totals(plant, withLoss(plant, order), recorded)
    }

    /** Linhas conferidas da OS, com quando e quem conferiu; o autor segue a regra de pessoas de [ReceiptLine.shown]. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> {
        if (orders.aggregate(plant, id).producesIntermediate) return intermediates.lines(plant, id, scope)
        return receipts.lines(plant, id).map {
            ReceiptLine(it.id, it.quantity, it.effective, it.revision, 0, ReceiptLine.shown(it.actor, scope), it.receivedAt)
        }
    }

    /**
     * Entradas internas e entregas externas de kits compartilham o mesmo limite e bloqueio da OS. A repetição da chave compara a
     * conferência e a perda que ela gravou ([KitCheck.recorded]).
     */
    private fun receiveKits(
        plant: PlantId,
        order: ProductionOrder,
        request: UUID,
        entry: KitCheck,
        actor: Actor,
        actorName: String,
        external: Boolean,
    ): FinishedBalance {
        val reported = reports.forOrder(plant, order.id)
        val current = balance(plant, order.view())
        val previous = KitCheck.recorded(receipts.quantityOf(plant, order.id, request), receipts.lossOf(plant, order.id, request))
        val accepted = ReceiptPolicy.acceptsKits(
            order,
            entry,
            previous,
            current.remaining,
            { this.external.outstandingKits(plant, order.id) },
            external,
        ) {
            ReceiptPolicy.unchecked(
                order,
                current.received,
                this.external.returned(plant, order.id),
                assembly.forOrder(plant, order.id),
                RoutingProgress.finished(order, reported),
            )
        }
        if (!accepted) return balance(plant, order, reported)
        check(plant, order, request, entry.quantity, actor, actorName, reported)
        lose(plant, order, request, entry.lost, actor, actorName, reported)
        if (!external) events.publishEvent(KitsReceived(plant, order.id, entry.quantity, entry.lost))
        return balance(plant, order, reported)
    }

    /** As unidades conferidas entram no estoque de acabados e conferem as separações; a conferência só de perdas não grava linha. */
    private fun check(
        plant: PlantId,
        order: ProductionOrder,
        request: UUID,
        quantity: Int,
        actor: Actor,
        actorName: String,
        reported: List<StageReport>,
    ) {
        if (quantity == 0) return
        receipts.insert(plant, order.id, request, quantity, actor, actorName)
        val separated = SeparatedKits.checkable(assembly.separated(plant, order), reported, quantity)
        assembly.receive(plant, order.id, request, quantity, separated)
        finished.receive(plant, order.productId, quantity)
    }

    /**
     * A perda depois do roteiro (A1) fica na tabela dela, com a chave da conferência, e vai às separações como uma perda na
     * última etapa do roteiro do produto ([SeparatedKitRoute.lose]): os produtos do kit voltam ao disponível de acabados, e as
     * peças separadas contam como usadas. Não baixa material, já apontado nas etapas, e vai ao Histórico de acessos.
     */
    private fun lose(
        plant: PlantId,
        order: ProductionOrder,
        request: UUID,
        lost: Int,
        actor: Actor,
        actorName: String,
        reported: List<StageReport>,
    ) {
        if (lost == 0) return
        receipts.insertLoss(plant, order.id, request, lost, actor, actorName)
        route.lose(plant, assembly.separated(plant, order), reported)
        val why = "OS ${order.number}: perda de $lost unidades depois do roteiro"
        audit.record(actor, AuditedOperation.ORDER_FINISHED_LOSS, "$plant/${order.id}", why)
    }
}

/** O disponível do [product] no estoque de acabados. */
private fun FinishedStock.free(plant: PlantId, product: UUID) = Quantity.of(balance(plant, product).available.toBigDecimal())

/** Os kits que terceiros já devolveram prontos à OS [order]. */
private fun ExternalKitBacklog.returned(plant: PlantId, order: UUID) = returnedKits(plant, listOf(order)).getOrDefault(order, 0L)

/**
 * O saldo da conferência com o que a OS terminou ([produced], também o que o terceiro devolveu): a OS encerrada separa dele o não
 * produzido (R2-09).
 * [checkable] é o "Por conferir" da OS de kits ([ReceiptPolicy.checkable], T2-12); no intermediário, o que falta do lote.
 * [finishedLost] são as unidades perdidas depois do roteiro do produto, que só a OS com ele aponta ([finishedLossAllowed], A1), e
 * [partnerLost], as que se perderam no terceiro que as montou.
 */
data class ReceiptTotals(
    val balance: FinishedBalance,
    val produced: Long,
    val checkable: Long,
    val finishedLost: Long = 0,
    val finishedLossAllowed: Boolean = false,
    val partnerLost: Long = 0,
)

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
