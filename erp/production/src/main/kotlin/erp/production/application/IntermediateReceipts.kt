package erp.production.application

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.MaterialReference
import erp.production.api.FinishedBalance
import erp.production.api.InternalCostGate
import erp.production.api.KitsReceived
import erp.production.api.OrderOutput
import erp.production.api.StageReport
import erp.production.domain.IntermediateCheck
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.api.InternalProductionStock
import erp.stock.api.InternalReceiving
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.util.UUID

/** Uma conferência de intermediário: a chave da requisição, as unidades aprovadas e as perdas. */
data class IntermediateEntry(val request: UUID, val quantity: Int, val lost: Int)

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
    /** O que falta conferir é o lote mais o excedente pronto do subproduto ([RoutingProgress.readyExcess]), como na [receive]. */
    fun balance(plant: PlantId, order: ProductionOrder, output: OrderOutput, reports: List<StageReport>): FinishedBalance {
        val entries = internal.receipts(plant, order.id)
        val received = entries.sumOf { it.quantity }
        val lost = entries.sumOf { it.lost }
        val ordered = order.quantity + RoutingProgress.readyExcess(order, reports).toInt()
        return FinishedBalance.of(ordered, received, internal.available(plant, output.materialId), lost)
    }

    /** Uma repetição idempotente ou uma conferência recusada pela [ReceiptPolicy] não grava nem publica. */
    fun receive(
        plant: PlantId,
        order: ProductionOrder,
        output: OrderOutput,
        entry: IntermediateEntry,
        reports: List<StageReport>,
        actor: Actor,
        actorName: String,
    ) {
        val entries = checks(plant, order)
        val excess = RoutingProgress.readyExcess(order, reports)
        val finished = RoutingProgress.finished(order, reports) + excess
        if (!ReceiptPolicy.acceptsIntermediate(order, entry.request, entry.quantity, entry.lost, entries, finished, excess)) return
        costs.requireEstimate(plant, order.id)
        val material = MaterialReference(output.materialId, output.materialCode, output.materialName, output.unitId, output.unitCode)
        internal.receive(plant, InternalReceiving(order.id, entry.request, material, entry.quantity, entry.lost), actor, actorName)
        events.publishEvent(KitsReceived(plant, order.id, entry.quantity, entry.lost))
    }

    /** As conferências da OS: aprovadas e perdidas de cada uma. */
    fun checks(plant: PlantId, order: ProductionOrder) =
        internal.receipts(plant, order.id).map { IntermediateCheck(it.id, it.quantity, it.lost) }

    /** O autor de cada conferência aparece só para quem vê o campo de pessoas das OS. */
    fun lines(plant: PlantId, id: UUID, scope: RecordScope): List<ReceiptLine> {
        val people = scope.allowsField(Permission.ORDERS_PEOPLE)
        return internal.receipts(plant, id).map {
            ReceiptLine(it.id, it.quantity, it.quantity, 0, it.lost, it.actor.takeIf { people }, it.receivedAt)
        }
    }
}
