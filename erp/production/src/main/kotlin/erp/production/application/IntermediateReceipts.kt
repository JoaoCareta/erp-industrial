package erp.production.application

import erp.access.api.RecordScope
import erp.engineering.api.MaterialReference
import erp.production.api.FinishedBalance
import erp.production.api.InternalCostGate
import erp.production.api.OrderOutput
import erp.production.domain.IntermediateCheck
import erp.production.domain.LotYield
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.StageReport
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.InternalProductionStock
import erp.stock.api.InternalReceiving
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.util.UUID

/** Uma conferência de intermediário: a chave com quem a assina, as unidades aprovadas e as perdas. */
data class IntermediateEntry(val signed: SignedRequest, val quantity: Int, val lost: Int)

/**
 * Conferência das OS de intermediário: a produção entra no razão de materiais da fábrica, com as perdas, e exige a
 * estimativa de custo. Roda dentro da transação de [ReceiptService], que já bloqueou a OS.
 */
@Component
class IntermediateReceipts(
    private val internal: InternalProductionStock,
    private val costs: InternalCostGate,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O que falta conferir é o que o roteiro ainda entrega do lote ([LotYield.attainable]: a perdida no roteiro não fica
     * para conferir) mais o excedente pronto do produto intermediário ([RoutingProgress.readyExcess]), como na
     * [receive]. Com a OS aberta, diz também se falta a estimativa de custo que a conferência exige.
     */
    fun balance(plant: PlantId, work: OrderInWork, output: OrderOutput, reports: List<StageReport>): FinishedBalance {
        val order = work.order
        val entries = internal.receipts(plant, order.id)
        val received = entries.sumOf { it.quantity }
        val lost = entries.sumOf { it.lost }
        val missing = order.closedAt == null && !costs.hasEstimate(plant, order.id)
        return ReceiptPolicy.balance(expected(work, reports), received, internal.available(plant, output.materialId), lost)
            .copy(estimateMissing = missing)
    }

    private fun expected(work: OrderInWork, reports: List<StageReport>) =
        (LotYield.attainable(work, reports) + RoutingProgress.readyExcess(work, reports)).toInt()

    /** O que falta conferir de cada OS de [orders], pela conta do [balance], com o resolvido de todas numa leitura. */
    fun remaining(plant: PlantId, orders: List<OrderInWork>, reports: Map<UUID, List<StageReport>>): Map<UUID, Int> {
        val settled = internal.settled(plant, orders.map { it.order.id })
        return orders.associate { work ->
            val id = work.order.id
            val checked = settled.getOrDefault(id, 0).toInt()
            id to ReceiptPolicy.balance(expected(work, reports[id].orEmpty()), checked, Quantity.ZERO, 0).remaining
        }
    }

    /** Uma repetição idempotente ou uma conferência recusada pela [ReceiptPolicy] não grava nem publica. */
    fun receive(plant: PlantId, work: OrderInWork, output: OrderOutput, entry: IntermediateEntry, reports: List<StageReport>) {
        val order = work.order
        val signed = entry.signed
        val entries = checks(plant, order)
        val excess = RoutingProgress.readyExcess(work, reports)
        val finished = RoutingProgress.finished(work, reports) + excess
        if (!ReceiptPolicy.acceptsIntermediate(order, signed.key, entry.quantity, entry.lost, entries, finished, excess)) return
        costs.requireEstimate(plant, order.id)
        val material = MaterialReference(output.materialId, output.materialCode, output.materialName, output.unitId, output.unitCode)
        val receiving = InternalReceiving(order.id, signed.key, material, entry.quantity, entry.lost)
        internal.receive(plant, receiving, signed.actor, signed.actorName)
        events.publishEvent(KitsReceived(plant, order.id, entry.quantity, entry.lost))
    }

    /** As conferências da OS: aprovadas e perdidas de cada uma. */
    fun checks(plant: PlantId, order: ProductionOrder) =
        internal.receipts(plant, order.id).map { IntermediateCheck(it.id, it.quantity, it.lost) }

    /** As conferências do intermediário, com o autor pela regra de pessoas de [ReceiptLine.shown]. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> = internal.receipts(plant, id).map {
        ReceiptLine(it.id, it.quantity, it.quantity, 0, it.lost, ReceiptLine.shown(it.actor, scope), it.receivedAt)
    }
}
