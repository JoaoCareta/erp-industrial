package erp.production.application

import erp.production.api.Execution
import erp.production.api.ExternalKitBacklog
import erp.production.api.PlannedMaterial
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.production.domain.MaterialUse
import erp.production.domain.PlannedMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageStartRules.withStarts
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Quantos apontamentos o histórico da fábrica devolve, do mais recente. */
const val HISTORY_LIMIT = 500

/** O Kanban, o andamento da OS e o histórico, derivados dos apontamentos de etapa que o [StageReporting] grava. */
@Service
class ExecutionService(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val external: ExternalKitBacklog,
    private val progress: OrderProgress,
    private val starts: StageStarts,
) : StageTotals {
    /** O andamento das OS liberadas e abertas, com os inícios abertos de cada etapa; [me] vê a chave dos seus. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(plant: PlantId, me: Actor): List<Execution> {
        val work = progress.open(plant)
        val open = starts.open(plant, work.map { it.orderId })
        return work.map { it.withStarts(open[it.orderId].orEmpty(), me) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun detail(plant: PlantId, id: UUID, me: Actor): Execution {
        val order = progress.order(plant, id)
        val open = starts.open(plant, listOf(id))[id].orEmpty()
        return progress.of(plant, order, reports.forOrder(plant, id)).withStarts(open, me)
    }

    /** O previsto exato do apontamento [command] sobre os já gravados, pela conta da baixa automática (o Kanban o mostra). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun planned(plant: PlantId, id: UUID, command: StageCommand): List<PlannedMaterial> {
        val order = external.routed(plant, orders.required(plant, id))
        return PlannedMaterials.named(order, MaterialUse.planned(order, reports.forOrder(plant, id), command))
    }

    /** Histórico consolidado para quem administra a fábrica: os últimos [HISTORY_LIMIT] apontamentos, do mais recente. */
    @Transactional(readOnly = true)
    fun history(plant: PlantId): List<StageReportEntry> = reports.recent(plant, HISTORY_LIMIT)

    override fun rows(plant: PlantId): List<StageTotal> = RoutingProgress.columns(progress.open(plant))
}
