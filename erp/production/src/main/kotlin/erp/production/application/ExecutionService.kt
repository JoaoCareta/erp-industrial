package erp.production.application

import erp.production.api.Execution
import erp.production.api.StageReportEntry
import erp.production.api.StageReported
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.production.domain.MaterialUse
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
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

/** Quantos apontamentos o histórico da fábrica devolve, do mais recente. */
const val HISTORY_LIMIT = 500

/** Apontamentos de etapa e consumo real de material, com o Kanban derivado deles. */
@Service
class ExecutionService(
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) : StageTotals {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(plant: PlantId): List<Execution> {
        val byOrder = reports.forOpenOrders(plant)
        return repository.released(plant).map { RoutingProgress.of(it, byOrder[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(plant: PlantId, id: UUID): Execution = RoutingProgress.of(repository.required(plant, id), reports.forOrder(plant, id))

    /** Histórico consolidado para quem administra a fábrica: os últimos [HISTORY_LIMIT] apontamentos, do mais recente. */
    @Transactional(readOnly = true)
    fun history(plant: PlantId): List<StageReportEntry> = reports.recent(plant, HISTORY_LIMIT)

    override fun rows(plant: PlantId): List<StageTotal> = RoutingProgress.columns(board(plant))

    /**
     * O mesmo bloqueio protege a liberação, o saldo por etapa e a deduplicação da OS até o commit do consumo. O apontamento
     * baixa sozinho os insumos da etapa, mais o ajuste do operador (composição, 7.2).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun report(
        group: GroupId,
        plant: PlantId,
        id: UUID,
        request: UUID,
        command: StageCommand,
        actor: Actor,
        actorName: String,
    ): Execution {
        val order = repository.required(plant, id, lock = true)
        val before = RoutingProgress.of(order, reports.forOrder(plant, id))
        if (!RoutingProgress.accepts(order, before, request, command)) return before
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.consume(group, plant, id, request, MaterialUse.debit(order, before.reports, command), actor, occurredAt)
        reports.insert(plant, id, request, command, actor, actorName, occurredAt)
        events.publishEvent(StageReported(plant, id, command.pieceIndex, command.stepIndex, command.quantity, command.lost))
        return RoutingProgress.of(order, reports.forOrder(plant, id))
    }
}
