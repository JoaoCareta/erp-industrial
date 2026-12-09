package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.production.api.Execution
import erp.production.api.StageReportReversed
import erp.production.domain.RoutingProgress
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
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
    private val receipts: ReceiptService,
    private val audit: OperationAudit,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS vem antes de ler apontamentos, estornos e conferências, e segura até a devolução do consumo: o estorno
     * e o apontamento da etapa seguinte, ou dois estornos do mesmo apontamento, nunca decidem sobre o mesmo saldo.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverse(plant: PlantId, id: UUID, request: UUID, report: UUID, actor: Actor, actorName: String): Execution {
        val order = repository.required(plant, id, lock = true)
        val recorded = reports.forOrder(plant, id)
        val checked = receipts.balance(plant, order)
        val delivered = checked.received.toLong() + checked.lost
        if (!RoutingProgress.acceptsReversal(order, recorded, reports.reversals(plant, id), request, report, delivered)) {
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
