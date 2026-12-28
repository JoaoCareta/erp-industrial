package erp.production.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.ExternalKitBacklog
import erp.production.api.FinishedBalance
import erp.production.api.OrderView
import erp.production.api.StageReport
import erp.production.domain.KitCheck
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.toReceive
import erp.production.domain.withFinishedLoss
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** O que falta conferir de cada OS e o que já foi conferido: as contas da conferência ([ReceiptPolicy]), que o [ReceiptService] grava. */
@Service
class ReceiptQuery(
    private val orders: OrderService,
    private val receipts: KitReceiptRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val intermediates: IntermediateReceipts,
    private val reports: StageReports,
) {
    fun balance(plant: PlantId, order: OrderView): FinishedBalance = ReceiptPolicy.balance(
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

    fun balance(plant: PlantId, order: ProductionOrder, reported: List<StageReport>) =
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

    /** O que a OS já terminou e ninguém conferiu ainda. */
    fun finishedUnchecked(plant: PlantId, order: ProductionOrder): Long =
        unchecked(plant, order)(RoutingProgress.finished(order, reports.forOrder(plant, order.id)))

    /** A [order] com as unidades perdidas depois do roteiro do produto (A1), lidas só quando ela tem esse roteiro. */
    fun withLoss(plant: PlantId, order: ProductionOrder) = order.withFinishedLoss { receipts.finishedLost(plant, order.id) }

    /**
     * A OS com as etapas feitas por terceiros (R1-07), em que as devolvidas na última etapa terminam kits e unidades, e com a
     * perda depois do roteiro ([withLoss]).
     */
    fun routed(plant: PlantId, id: UUID, lock: Boolean = false) = withLoss(plant, external.routed(plant, orders.aggregate(plant, id, lock)))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun current(plant: PlantId, id: UUID): ReceiptTotals {
        val order = routed(plant, id)
        return totals(plant, order, reports.forOrder(plant, order.id))
    }

    /**
     * O saldo da conferência, o que já ficou pronto e, nos kits, o que a conferência interna aceita agora (T2-12). Os kits prontos
     * são os recebidos, também os do terceiro, os perdidos depois do roteiro e os que ninguém conferiu.
     */
    fun totals(plant: PlantId, order: ProductionOrder, reported: List<StageReport>): ReceiptTotals {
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

    /**
     * Se a conferência [entry] da OS de kits grava, com o que ainda falta conferir, ou nada muda porque a chave [request] repete a
     * que já gravou ([KitCheck.recorded]). [external] diz que os kits vieram do terceiro.
     */
    fun accepts(
        plant: PlantId,
        order: ProductionOrder,
        request: UUID,
        entry: KitCheck,
        reported: List<StageReport>,
        external: Boolean,
    ): Boolean {
        val current = balance(plant, order.view())
        val previous = KitCheck.recorded(receipts.quantityOf(plant, order.id, request), receipts.lossOf(plant, order.id, request))
        return ReceiptPolicy.acceptsKits(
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
    }

    /** Linhas conferidas da OS, com quando e quem conferiu; o autor segue a regra de pessoas de [ReceiptLine.shown]. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> {
        if (orders.aggregate(plant, id).producesIntermediate) return intermediates.lines(plant, id, scope)
        return receipts.lines(plant, id).map {
            ReceiptLine(it.id, it.quantity, it.effective, it.revision, 0, ReceiptLine.shown(it.actor, scope), it.receivedAt)
        }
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
