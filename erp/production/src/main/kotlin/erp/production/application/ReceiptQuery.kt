package erp.production.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.ExternalKitBacklog
import erp.production.api.FinishedBalance
import erp.production.api.OrderView
import erp.production.domain.KitCheck
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.StageReport
import erp.production.domain.toReceive
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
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
    private val progress: OrderProgress,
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
     * O saldo da OS de kits, sem os perdidos no roteiro do produto, depois dele nem no terceiro no que falta
     * conferir.
     */
    private fun kits(plant: PlantId, work: OrderInWork, reported: List<StageReport>) = ReceiptPolicy.balance(
        work.order.quantity,
        receipts.received(plant, work.order.id),
        finished.free(plant, work.order.productId),
        ReceiptPolicy.routeLost(work.order, reported),
        work.finishedLost + ReceiptPolicy.partnerLost(work),
    )

    fun balance(plant: PlantId, work: OrderInWork, reported: List<StageReport>) =
        work.order.output?.let { intermediates.balance(plant, work, it, reported) }
            ?: kits(plant, work, reported)

    /**
     * Para o total que o roteiro terminar, o que sobra depois da conferência desta OS: nos kits, sem os que voltaram de terceiros
     * e com os montados pela separação, sem os perdidos depois do roteiro ([ReceiptPolicy.unchecked]); no intermediário, as
     * aprovadas e as perdidas.
     */
    fun unchecked(plant: PlantId, work: OrderInWork): (Long) -> Long {
        val order = work.order
        if (order.producesIntermediate) {
            val entries = intermediates.checks(plant, order)
            return { ReceiptPolicy.unchecked(entries, it) }
        }
        val received = receipts.received(plant, order.id)
        val returned = external.returned(plant, order.id)
        return { ReceiptPolicy.unchecked(work, received, returned, it) }
    }

    /** O que a OS já terminou e ninguém conferiu ainda. */
    fun finishedUnchecked(plant: PlantId, work: OrderInWork): Long =
        unchecked(plant, work)(RoutingProgress.finished(work, reports.forOrder(plant, work.order.id)))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun current(plant: PlantId, id: UUID): ReceiptTotals = totals(plant, progress.order(plant, id), reports.forOrder(plant, id))

    /** O que falta conferir de cada uma das [orders] de intermediário, com uma leitura de cada coisa para todas. */
    fun remaining(plant: PlantId, orders: List<ProductionOrder>): Map<UUID, Int> =
        intermediates.remaining(plant, progress.orders(plant, orders), reports.forOrders(plant, orders.map { it.id }))

    /**
     * O saldo da conferência, o que já ficou pronto e, nos kits, o que a conferência interna aceita agora. Os kits prontos
     * são os recebidos, também os do terceiro, os perdidos depois do roteiro e os que ninguém conferiu.
     */
    fun totals(plant: PlantId, work: OrderInWork, reported: List<StageReport>): ReceiptTotals {
        val order = work.order
        val balance = balance(plant, work, reported)
        val produced = RoutingProgress.finished(work, reported)
        if (order.producesIntermediate) return ReceiptTotals(balance, produced, balance.remaining.toLong())
        val toReceive = order.toReceive(balance.received)
        val unchecked = ReceiptPolicy.unchecked(work, balance.received, external.returned(plant, order.id), produced)
            .coerceIn(0, toReceive.toLong())
        val checkable = ReceiptPolicy.checkable(toReceive, external.outstandingKits(plant, order.id), unchecked)
        return ReceiptTotals(
            ReceiptPolicy.withMade(balance, work.partner.awayKits, unchecked),
            balance.received + work.finishedLost + unchecked,
            checkable,
            work.finishedLost,
            order.finishedLossAllowed,
            ReceiptPolicy.partnerLost(work),
        )
    }

    /**
     * Se a conferência [entry] da OS de kits grava, com o que ainda falta conferir, ou nada muda porque a chave [request] repete a
     * que já gravou ([KitCheck.recorded]). [external] diz que os kits vieram do terceiro.
     */
    fun accepts(
        plant: PlantId,
        work: OrderInWork,
        request: UUID,
        entry: KitCheck,
        reported: List<StageReport>,
        external: Boolean,
    ): Boolean {
        val order = work.order
        val current = balance(plant, order.view())
        val previous = KitCheck.recorded(receipts.quantityOf(plant, order.id, request), receipts.lossOf(plant, order.id, request))
        return ReceiptPolicy.acceptsKits(
            work,
            entry,
            previous,
            current.remaining,
            { this.external.outstandingKits(plant, order.id) },
            external,
        ) {
            ReceiptPolicy.unchecked(
                work,
                current.received,
                this.external.returned(plant, order.id),
                RoutingProgress.finished(work, reported),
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
 * produzido.
 * [checkable] é o "Por conferir" da OS de kits ([ReceiptPolicy.checkable]); no intermediário, o que falta do lote.
 * [finishedLost] são as unidades perdidas depois do roteiro do produto, que só a OS com ele aponta ([finishedLossAllowed]), e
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
