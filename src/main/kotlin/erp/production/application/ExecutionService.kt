package erp.production.application

import erp.production.api.Execution
import erp.production.api.StageReportEntry
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantChanged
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

/** Apontamentos de etapa e consumo real de material, com o Kanban derivado deles. */
@Service
class ExecutionService(
    private val orders: OrderService,
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) : StageTotals {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(plant: String): List<Execution> {
        val byOrder = reports.forOpenOrders(plant)
        return repository.released(plant).map { RoutingProgress.of(it, byOrder[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(plant: String, id: UUID): Execution = RoutingProgress.of(orders.aggregate(plant, id), reports.forOrder(plant, id))

    /** Histórico consolidado para quem administra a fábrica: os últimos [limit] apontamentos, do mais recente. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun history(plant: String, limit: Int = 500): List<StageReportEntry> {
        val byId = repository.list(plant).associateBy { it.id }
        // A chave estrangeira prende o apontamento à OS da unidade, e o roteiro da OS fica congelado na liberação.
        return reports.recent(plant, limit).map { (orderId, r) ->
            val order = byId.getValue(orderId)
            val piece = order.pieces[r.pieceIndex]
            StageReportEntry(
                orderId, order.number, piece.name, piece.steps[r.stepIndex],
                r.quantity, r.lost, r.consumption, r.actor.orEmpty(), r.occurredAt,
            )
        }
    }

    override fun rows(plant: String): List<StageTotal> = RoutingProgress.columns(board(plant))

    /** O mesmo bloqueio protege a liberação, o saldo por etapa e a deduplicação da OS até o commit do consumo. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun report(plant: String, id: UUID, request: UUID, command: StageCommand, actor: Actor, actorName: String): Execution {
        events.publishEvent(PlantChanged(PlantId(plant)))
        val order = orders.aggregate(plant, id, lock = true)
        val before = RoutingProgress.of(order, reports.forOrder(plant, id))
        if (!RoutingProgress.accepts(order, before, request, command)) return before
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        command.consumption?.let {
            reservations.consume(plant, id, request, it.materialId, it.quantity.toBigDecimal(), actor, occurredAt)
        }
        reports.insert(plant, id, request, command, actor, actorName, occurredAt)
        return RoutingProgress.of(order, reports.forOrder(plant, id))
    }
}
