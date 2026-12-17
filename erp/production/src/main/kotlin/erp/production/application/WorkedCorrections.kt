package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantAccess
import erp.production.api.ExternalKitBacklog
import erp.production.api.StageReport
import erp.production.domain.ProductionOrder
import erp.production.domain.WorkedTime
import erp.stock.api.AssemblyStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Correção do tempo de um apontamento pelo administrador: lançamento só de inclusão, a mais recente vale. */
@Service
class WorkedCorrections(
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val fixes: WorkedFixes,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val audit: OperationAudit,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS vem antes de ler os apontamentos, como no estorno: a correção e o estorno do mesmo apontamento, ou duas
     * correções dele, nunca decidem sobre o mesmo estado. A chave repetida não grava, não audita nem publica.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun correct(access: PlantAccess, id: UUID, request: UUID, report: UUID, minutes: Int) {
        val order = external.routed(access.plant, assembly.separated(access.plant, repository.required(access.plant, id, lock = true)))
        if (WorkedTime.repeats(fixes.correction(access.plant, id, request), report, minutes)) return
        val target = reports.forOrder(access.plant, id).find { it.requestId == report }
        val fixed = WorkedTime.correction(target, minutes)
        val at = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        if (!fixes.correct(access, id, request, report, fixed, at)) return
        announce(access, id, order, checkNotNull(target), fixed)
    }

    private fun announce(access: PlantAccess, id: UUID, order: ProductionOrder, applied: StageReport, fixed: Long) {
        val step = checkNotNull(order.route(applied.pieceIndex)?.getOrNull(applied.stepIndex)) { "Apontamento fora do roteiro da OS" }
        val before = applied.workedMinutes?.toString() ?: "sem tempo"
        audit.record(
            access.actor,
            AuditedOperation.STAGE_REPORT_WORKED_CORRECTION,
            "${access.plant}/$id",
            "Tempo do apontamento de ${applied.quantity} em ${step.name} na OS ${order.number}: de $before para $fixed min",
        )
        events.publishEvent(StageWorkedCorrected(access.plant, id, applied.requestId))
    }
}
