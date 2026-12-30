package erp.production.application

import erp.access.api.OperationAudit
import erp.engineering.api.ProductionCatalog
import erp.production.domain.ExcessCost
import erp.production.domain.Execution
import erp.production.domain.OrderInWork
import erp.production.domain.RoutingProgress
import erp.production.domain.StageReport
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StockReservations
import erp.stock.api.production.StockedParts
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
    private val progress: OrderProgress,
    private val reports: StageReports,
    private val guard: ReversalGuard,
    private val route: SeparatedKitRoute,
    private val audit: OperationAudit,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS vem antes de ler apontamentos, estornos e conferências, e segura até a devolução do consumo: o estorno
     * e o apontamento da etapa seguinte, ou dois estornos do mesmo apontamento, nunca decidem sobre o mesmo saldo. As peças
     * travam depois da OS e antes dos materiais: o Estoque confere e tira as peças que o apontamento pôs nele ([ReversalGuard]).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverse(group: GroupId, plant: PlantId, id: UUID, request: UUID, report: UUID, actor: Actor, actorName: String): Execution {
        val work = progress.order(plant, id, lock = true)
        val order = work.order
        val recorded = reports.forOrder(plant, id)
        val parts = guard.accepts(group, plant, work, recorded, reports.reversals(plant, id), request, report)
            ?: return progress.of(plant, work, recorded)
        guard.unstock(group, plant, id, parts, request, actor)
        val occurredAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        guard.restore(plant, id, report, actor, occurredAt)
        reports.reverse(plant, id, request, report, actor, actorName, occurredAt)
        val after = reports.forOrder(plant, id)
        // O estorno da perda grava nas separações: a resposta sai do andamento relido.
        route.lose(plant, work, after)
        // O histórico de acessos não lê a Produção: o motivo cita a etapa, a quantidade e a OS pelo número, não o id.
        val reversed = recorded.first { it.requestId == report }
        val step = checkNotNull(order.route(reversed.pieceIndex)?.getOrNull(reversed.stepIndex)) { "Apontamento fora do roteiro da OS" }
        audit.record(
            actor,
            ProductionOperation.STAGE_REPORT_REVERSAL,
            "$plant/$id",
            "Estorno do apontamento de ${reversed.quantity} em ${step.name} na OS ${order.number}",
        )
        events.publishEvent(StageReportReversed(plant, id, report))
        return progress.of(plant, progress.refreshed(plant, work), after)
    }
}

/**
 * As peças que o estorno tira do estoque: as [completed] (peça → quantidade concluídas na última etapa) e o [excess] que o
 * apontamento mandou ao estoque, se mandou.
 */
data class ReversedParts(val completed: Map<UUID, Long>, val excess: StockedParts?)

/** O que o estorno confere e desfaz fora dos apontamentos: a conferência da OS, as peças que ela já pôs no estoque e o consumo. */
@Component
class ReversalGuard(
    private val catalog: ProductionCatalog,
    private val receipts: ReceiptQuery,
    private val entries: PartStockEntries,
    private val completed: CompletedOrderParts,
    private val reservations: StockReservations,
) {
    /**
     * A regra do roteiro ([RoutingProgress.acceptsReversal]) com o que a conferência já tirou dele. Devolve as peças que o
     * apontamento pôs no estoque, ou nulo na repetição.
     */
    fun accepts(
        group: GroupId,
        plant: PlantId,
        work: OrderInWork,
        recorded: List<StageReport>,
        reversals: Map<UUID, UUID>,
        request: UUID,
        report: UUID,
    ): ReversedParts? {
        if (!RoutingProgress.acceptsReversal(work, recorded, reversals, request, report, receipts.unchecked(plant, work))) return null
        val order = work.order
        val sheet = { catalog.sheet(group, order.productId, order.version).pieces.map { it.partId } }
        val target = recorded.first { it.requestId == report }
        val excess = ExcessCost.stocked(order, target)?.let {
            val stage = ExcessCost.stage(order, target.pieceIndex, target.stepIndex)
            StockedParts(report, order.id, order.partOf(target.pieceIndex, sheet), stage, it, null)
        }
        return ReversedParts(order.completedBy(target, sheet), excess)
    }

    /**
     * O Estoque trava as peças, confere o livre mais as que a OS [id] guarda e desfaz a entrada do excedente com o movimento
     * [request] do estorno.
     */
    fun unstock(group: GroupId, plant: PlantId, id: UUID, parts: ReversedParts, request: UUID, actor: Actor) {
        val held = if (parts.completed.isEmpty()) emptyMap() else completed.held(group, plant, id)
        entries.reverse(group, plant, parts.completed, parts.excess, request, actor, held)
    }

    /** Depois das peças ([unstock]), o consumo do apontamento [report] volta aos materiais. */
    fun restore(plant: PlantId, id: UUID, report: UUID, actor: Actor, occurredAt: LocalDateTime) =
        reservations.restore(plant, id, report, actor, occurredAt)
}
