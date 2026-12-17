package erp.production.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.production.api.Execution
import erp.production.api.ExternalKitBacklog
import erp.production.domain.ProductionOrder
import erp.production.domain.ProductionView
import erp.production.domain.StageStart
import erp.production.domain.StageStartRules
import erp.production.domain.StageStartRules.withStarts
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.StockReservations
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Início da etapa no Kanban (início e fim da tarefa). Iniciar e cancelar travam a OS, como o apontamento que consome o início:
 * um nunca decide sobre o início que o outro está tirando.
 */
@Service
class StageStartService(
    private val repository: OrderRepository,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val assembly: AssemblyStock,
    private val external: ExternalKitBacklog,
    private val starts: StageStarts,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /** Marca o início de [access] na etapa; a repetição da chave e o segundo início da pessoa nela não gravam nem publicam. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun start(access: PlantAccess, id: UUID, request: UUID, pieceIndex: Int, stepIndex: Int): Execution {
        val (order, progress) = locked(access.plant, id)
        val open = starts.open(access.plant, listOf(id))[id].orEmpty()
        val at = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        val start = StageStart(request, pieceIndex, stepIndex, access.actor, access.actorName, at)
        if (!StageStartRules.acceptsStart(order, progress, open, start) || !starts.insert(access, id, request, pieceIndex, stepIndex, at)) {
            return progress.withStarts(open, access.actor)
        }
        events.publishEvent(StageStarted(access.plant, id, pieceIndex, stepIndex))
        return progress.withStarts(open + start, access.actor)
    }

    /** Tira o início [request] de [me]; o de outra conta, ou o que já não está aberto, fica como está, sem fato. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(plant: PlantId, id: UUID, request: UUID, me: Actor): Execution {
        val progress = locked(plant, id).second
        val open = starts.open(plant, listOf(id))[id].orEmpty()
        if (!StageStartRules.cancels(open, request, me) || !starts.remove(plant, id, request)) return progress.withStarts(open, me)
        events.publishEvent(StageStartCancelled(plant, id, request))
        return progress.withStarts(open.filterNot { it.id == request }, me)
    }

    /** A OS travada, com as etapas de terceiros e as separações, e o andamento dela. */
    private fun locked(plant: PlantId, id: UUID): Pair<ProductionOrder, Execution> {
        val order = external.routed(plant, assembly.separated(plant, repository.required(plant, id, lock = true)))
        return order to reservations.progress(plant, order, reports.forOrder(plant, id))
    }
}

/**
 * Iniciar e cancelar a etapa pelo Kanban, autorizados e recortados como o apontamento ([ProductionVisibility.boardCommand]).
 * O cancelamento não exige o setor da etapa, só ver a OS e apontar em algum setor: quem mudou de setor ainda tira o início que
 * deixou aberto, e o de outra conta nunca sai ([StageStartRules.cancels]).
 */
@Service
class StageStartVisibility(
    private val visibility: ProductionVisibility,
    private val authorizer: Authorizer,
    private val orders: OrderService,
    private val starts: StageStartService,
) {
    fun start(actor: Actor, plant: PlantId, id: UUID, request: UUID, pieceIndex: Int, stepIndex: Int): Execution {
        val board = visibility.boardCommand(actor, plant, id, pieceIndex, stepIndex)
        val result = starts.start(board.access, id, request, pieceIndex, stepIndex)
        return visibility.execution(plant, board.filter, ProductionView.BOARD, result) ?: unavailableOrder()
    }

    fun cancel(actor: Actor, plant: PlantId, id: UUID, request: UUID): Execution {
        val view = ProductionView.BOARD
        val reading = authorizer.scope(actor, view.open, plant)
        val filter = view.projection(visibility.sectors(plant), reading, authorizer.scope(actor, Permission.BOARD_REPORT, plant))
        if (filter.order(orders.get(plant, id)) == null) unavailableOrder()
        return visibility.execution(plant, filter, view, starts.cancel(plant, id, request, actor)) ?: unavailableOrder()
    }
}
