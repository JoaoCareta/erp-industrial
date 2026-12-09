package erp.production.application

import erp.access.api.PlantAccess
import erp.production.api.Execution
import erp.production.api.MaterialCosts
import erp.production.api.PlannedMaterial
import erp.production.api.StageReported
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.production.domain.MaterialUse
import erp.production.domain.PlannedMaterials
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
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
    private val costs: MaterialCosts,
    private val excess: ExcessEntries,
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

    /** O previsto exato do apontamento [command] sobre os já gravados, pela conta da baixa automática (o Kanban o mostra). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun planned(plant: PlantId, id: UUID, command: StageCommand): List<PlannedMaterial> {
        val order = repository.required(plant, id)
        return PlannedMaterials.named(order, MaterialUse.planned(order, reports.forOrder(plant, id), command))
    }

    /** Histórico consolidado para quem administra a fábrica: os últimos [HISTORY_LIMIT] apontamentos, do mais recente. */
    @Transactional(readOnly = true)
    fun history(plant: PlantId): List<StageReportEntry> = reports.recent(plant, HISTORY_LIMIT)

    override fun rows(plant: PlantId): List<StageTotal> = RoutingProgress.columns(board(plant))

    /**
     * O mesmo bloqueio protege a liberação, o saldo por etapa e a deduplicação da OS até o commit do consumo. O apontamento
     * baixa o consumo real de cada material e grava o previsto e o custo médio daquele momento (Economia). Sem [wholePlant], só
     * o material previsto na etapa. O excedente que vai ao estoque de peças entra antes da baixa (OS → peças → materiais).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun report(access: PlantAccess, id: UUID, request: UUID, command: StageCommand, wholePlant: Boolean = true): Execution {
        val plant = access.plant
        val order = repository.required(plant, id, lock = true)
        val before = RoutingProgress.of(order, reports.forOrder(plant, id))
        if (!RoutingProgress.accepts(order, before, request, command)) return before
        val used = ReportMaterials.of(order, before.reports, command, wholePlant)
        val prices = if (used.isEmpty()) emptyMap() else costs.average(access.group, plant, used.map { it.materialId }.toSet())
        val materials = used.map { it.copy(unitCost = prices[it.materialId]) }
        excess.enter(access, order, before.reports, materials, request, command)
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        reservations.consume(access.group, plant, id, request, ReportMaterials.debit(order, materials), access.actor, occurredAt)
        reports.insert(access, id, request, command, materials, occurredAt)
        events.publishEvent(StageReported(plant, id, command.pieceIndex, command.stepIndex, command.quantity, command.lost))
        return RoutingProgress.of(order, reports.forOrder(plant, id))
    }
}
