package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.engineering.api.ProductionCatalog
import erp.production.api.Execution
import erp.production.api.PartReversals
import erp.production.api.StageReport
import erp.production.api.StageReportReversed
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Estorno do apontamento errado (Economia): as peças voltam à etapa e o consumo ao estoque. */
@Service
class ReportReversals(
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val guard: ReversalGuard,
    private val audit: OperationAudit,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS vem antes de ler apontamentos, estornos e conferências, e segura até a devolução do consumo: o estorno
     * e o apontamento da etapa seguinte, ou dois estornos do mesmo apontamento, nunca decidem sobre o mesmo saldo. As peças
     * travam depois da OS, na ordem da separação ([ReversalGuard]).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverse(group: GroupId, plant: PlantId, id: UUID, request: UUID, report: UUID, actor: Actor, actorName: String): Execution {
        val order = repository.required(plant, id, lock = true)
        val recorded = reports.forOrder(plant, id)
        if (!guard.accepts(group, plant, order, recorded, reports.reversals(plant, id), request, report)) {
            return RoutingProgress.of(order, recorded)
        }
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.restore(plant, id, report, actor, occurredAt)
        reports.reverse(plant, id, request, report, actor, actorName, occurredAt)
        audit.record(actor, AuditedOperation.STAGE_REPORT_REVERSAL, "$plant/$id", "Estorno do apontamento $report")
        events.publishEvent(StageReportReversed(plant, id, report))
        return RoutingProgress.of(order, reports.forOrder(plant, id))
    }
}

/** O que o estorno precisa conferir fora dos apontamentos: a conferência da OS e as peças que ela já pôs no estoque. */
@Component
class ReversalGuard(private val catalog: ProductionCatalog, private val receipts: ReceiptService, private val parts: PartReversals) {
    /**
     * A regra do roteiro ([RoutingProgress.acceptsReversal]) com o que a conferência já tirou dele; o estorno que tira peças
     * das concluídas pede ao Planejamento que trave as peças e confira o livre delas. Falso na repetição.
     */
    fun accepts(
        group: GroupId,
        plant: PlantId,
        order: ProductionOrder,
        recorded: List<StageReport>,
        reversals: Map<UUID, UUID>,
        request: UUID,
        report: UUID,
    ): Boolean {
        if (!RoutingProgress.acceptsReversal(order, recorded, reversals, request, report, receipts.unchecked(plant, order))) return false
        val sheet = { catalog.sheet(group, order.productId, order.version).pieces.map { it.partId } }
        val completed = order.completedBy(recorded.first { it.requestId == report }, sheet)
        if (completed.isNotEmpty()) parts.requireFree(group, plant, completed)
        return true
    }
}
