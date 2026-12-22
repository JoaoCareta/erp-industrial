package erp.production.application

import com.fasterxml.jackson.annotation.JsonInclude
import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PersonScopes
import erp.access.api.PlantAccess
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.production.api.BoardFinances
import erp.production.api.Execution
import erp.production.api.OrderView
import erp.production.api.PieceProgress
import erp.production.api.PlannedMaterial
import erp.production.api.PreviewField
import erp.production.api.ProtectedField
import erp.production.api.StageLocator
import erp.production.api.StageProgress
import erp.production.api.StageSectors
import erp.production.domain.OrderFilter
import erp.production.domain.ProductionView
import erp.production.domain.StageCommand
import erp.production.domain.StageProjection
import erp.production.domain.finishing
import erp.production.domain.ofReport
import erp.production.domain.responsible
import erp.production.domain.stageLanes
import erp.shared.kernel.Actor
import erp.shared.kernel.OrderLabel
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.kernel.notFound
import erp.shared.kernel.pageCursor
import org.springframework.stereotype.Service
import java.util.UUID

data class BoardPreview(val available: Boolean, val lanes: List<PreviewLane>)

/** Raia da prévia; [product] marca a etapa do roteiro do produto, separada da etapa de peça com o mesmo nome. */
data class PreviewLane(
    val name: Shown,
    val cards: List<PreviewCard>,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT) val product: Boolean = false,
)

data class PreviewCard(val order: String, val label: String, val fields: List<PreviewField>)

/** Leituras e apontamentos recortados pelo escopo de cada pessoa, conforme a [ProductionView]. */
@Service
class ProductionVisibility(
    private val plantSectors: PlantSectors,
    private val finances: BoardFinances,
    private val stageReports: StageReports,
    private val authorizer: Authorizer,
    private val people: PersonScopes,
    private val orders: OrderService,
    private val execution: ExecutionService,
    private val reversals: ReportReversals,
) : StageLocator {
    override fun sectors(plant: PlantId) = StageSectors(plantSectors.sectors(plant).map { it.id to it.name })

    override fun reportStages(plant: PlantId, reports: Collection<Pair<UUID, UUID>>) =
        if (reports.isEmpty()) emptyMap() else stageReports.stageNames(plant, reports)

    /** Projeção de uma OS depois que o chamador exigiu a fábrica inteira em [reading]. */
    fun fullOrder(plant: PlantId, reading: RecordScope, order: OrderView) =
        ProductionView.ORDERS.projection(sectors(plant), reading).fullOrder(order)

    /** Uma página pode vir com menos itens que o tamanho: o filtro de setores esconde as OS fora do alcance. */
    fun orders(actor: Actor, plant: PlantId, filter: OrderFilter, cursor: String?): Page<OrderView> {
        val view = viewing(actor, plant, ProductionView.ORDERS)
        val after = pageCursor(cursor, 1) { it[0].toLong() }
        return Page.of(orders.page(plant, filter, after, Page.SIZE + 1)) { listOf(it.number) }.map { it.mapNotNull(view::order) }
    }

    fun order(actor: Actor, plant: PlantId, id: UUID): OrderView {
        val filter = viewing(actor, plant, ProductionView.ORDERS)
        return filter.order(orders.get(plant, id)) ?: unavailableOrder()
    }

    fun board(actor: Actor, plant: PlantId): List<Execution> {
        val reading = authorizer.scope(actor, ProductionView.BOARD.open, plant)
        return board(plant, ProductionView.BOARD.projection(sectors(plant), reading), execution.board(plant, actor))
    }

    fun execution(actor: Actor, plant: PlantId, id: UUID, screen: String): Execution {
        val view = ProductionView.parse(screen)
        val filter = viewing(actor, plant, view)
        if (filter.order(orders.get(plant, id)) == null) unavailableOrder()
        return execution(plant, filter, view, execution.detail(plant, id, actor)) ?: unavailableOrder()
    }

    /** O previsto exato de [command] para o formulário do Kanban: só da etapa que a pessoa vê. */
    fun planned(actor: Actor, plant: PlantId, id: UUID, command: StageCommand): List<PlannedMaterial> {
        val filter = viewing(actor, plant, ProductionView.BOARD)
        val order = orders.get(plant, id)
        filter.order(order)?.let { filter.step(order, command.pieceIndex, command.stepIndex) } ?: unavailableOrder()
        return execution.planned(plant, id, command)
    }

    /** Quem alcança só alguns setores aponta somente nas etapas desses setores e só o material previsto na etapa. */
    fun report(actor: Actor, plant: PlantId, id: UUID, request: UUID, command: StageCommand): Execution {
        val board = boardCommand(actor, plant, id, command.pieceIndex, command.stepIndex)
        val result = execution.report(board.access, id, request, command, board.whole)
        return execution(plant, board.filter, ProductionView.BOARD, result) ?: unavailableOrder()
    }

    /**
     * Dia na fábrica, A2-15: o estorno vale no setor da etapa do apontamento ("Estornar apontamento" nesse setor), para quem
     * vê a etapa no Kanban ou em Ordens; a resposta vem recortada pela tela em que a pessoa vê a etapa. Quem não vê a etapa
     * recebe a OS como inexistente.
     */
    fun reverse(actor: Actor, plant: PlantId, id: UUID, request: UUID, report: UUID): Execution {
        val sector = sectors(plant).ofReport(orders.get(plant, id), stageReports.forOrder(plant, id), report)
        val board = authorizer.availableScope(actor, ProductionView.BOARD.open, plant)
        val view = ProductionView.reversal(board, authorizer.availableScope(actor, ProductionView.ORDERS.open, plant), sector)
        val access = authorizer.require(actor, Permission.BOARD_REVERSE, plant, sector)
        val result = reversals.reverse(access.group, plant, id, request, report, access.actor, access.actorName)
        return execution(plant, viewing(actor, plant, view), view, result) ?: notFound("OS ausente nesta unidade")
    }

    /** A prévia usa a concessão real da pessoa e o mesmo trabalho projetado do Kanban. */
    fun preview(actor: Actor, plant: PlantId, person: UUID): BoardPreview {
        people.requireAdministrator(actor, plant)
        val scope = people.scopeOf(plant, person, ProductionView.BOARD.open)
        if (!scope.granted) return BoardPreview(false, emptyList())
        val work = execution.board(plant, actor)
        return BoardPreview(true, lanes(board(plant, ProductionView.BOARD.projection(sectors(plant), scope), work)))
    }

    /** Valores financeiros entram nos cartões das etapas cujo setor libera o campo correspondente. */
    private fun board(plant: PlantId, filter: StageProjection, work: List<Execution>): List<Execution> {
        val visible = work.mapNotNull(filter::execution)
        val requested = visible.filter { order ->
            order.pieces.any { piece ->
                piece.steps.any { stage -> FINANCIAL_FIELDS.any { filter.allowsField(it, stage.name, stage.sectorId) } }
            }
        }.associate { it.orderId to it.productId }
        if (requested.isEmpty()) return visible
        val amounts = finances.values(plant, requested)
        return visible.map { order ->
            val entries = amounts[order.orderId].orEmpty()
            if (entries.isEmpty()) {
                order
            } else {
                order.copy(
                    pieces = order.pieces.map { piece ->
                        piece.copy(
                            steps = piece.steps.map { step ->
                                step.copy(
                                    fields = entries.filter {
                                        filter.allowsField(it.field, step.name, step.sectorId)
                                    }.map { PreviewField(it.label, it.value) },
                                )
                            },
                        )
                    },
                )
            }
        }
    }

    /** A execução [order] recortada pela tela [view]; no Kanban, com os valores financeiros que o setor da etapa libera. */
    internal fun execution(plant: PlantId, filter: StageProjection, view: ProductionView, order: Execution): Execution? =
        if (view == ProductionView.BOARD) board(plant, filter, listOf(order)).singleOrNull() else filter.execution(order)

    /**
     * O comando do Kanban na etapa [stepIndex] da peça [pieceIndex]: a OS à vista da pessoa e a concessão de apontar no setor
     * da etapa ([StageProjection.reportSector]).
     */
    internal fun boardCommand(actor: Actor, plant: PlantId, id: UUID, pieceIndex: Int, stepIndex: Int): BoardCommand {
        val reading = authorizer.scope(actor, ProductionView.BOARD.open, plant)
        val writing = authorizer.scope(actor, Permission.BOARD_REPORT, plant)
        val filter = ProductionView.BOARD.projection(sectors(plant), reading, writing)
        val order = orders.get(plant, id)
        if (filter.order(order) == null) unavailableOrder()
        val sector = filter.reportSector(order, pieceIndex, stepIndex, reading, writing)
        val access = authorizer.require(actor, Permission.BOARD_REPORT, plant, sector)
        return BoardCommand(filter, access, StageProjection.wholePlant(reading, writing))
    }

    /**
     * O recorte da tela [view] pela leitura da pessoa, pelo que ela pode apontar, onde a tela aponta, e pelo que ela pode
     * estornar.
     */
    private fun viewing(actor: Actor, plant: PlantId, view: ProductionView): StageProjection {
        val reading = authorizer.scope(actor, view.open, plant)
        val writing = view.report?.let { authorizer.availableScope(actor, it, plant) }
        val reversing = authorizer.availableScope(actor, Permission.BOARD_REVERSE, plant)
        return view.projection(sectors(plant), reading, writing, reversing)
    }

    private companion object {
        val FINANCIAL_FIELDS = listOf(ProtectedField.COSTS, ProtectedField.PRICES, ProtectedField.MARGIN)
    }
}

/** O recorte do Kanban, a concessão de apontar no setor da etapa e se a pessoa lê e aponta na fábrica inteira. */
internal class BoardCommand(val filter: StageProjection, val access: PlantAccess, val whole: Boolean)

/** A OS fora do alcance responde como inexistente: a pessoa não descobre que ela existe. */
internal fun unavailableOrder(): Nothing = notFound("OS ausente nesta unidade")

/** Uma raia por roteiro e etapa ([stageLanes]) e a raia Concluído no fim quando algum trecho que fecha a OS terminou. */
private fun lanes(work: List<Execution>): List<PreviewLane> {
    val lanes = work.stageLanes().map { stages ->
        val cards = stages.mapNotNull { (order, piece, step) ->
            step.takeIf { !it.available.isZero }?.let { previewCard(order, piece, it, it.available) }
        }
        PreviewLane(Shown.Plain(stages.first().third.name), cards, stages.first().second.product)
    }
    val finished = work.flatMap { order -> order.finishing().map { (piece, step) -> previewCard(order, piece, step, step.completed) } }
    return lanes + listOfNotNull(PreviewLane(Shown.Finished, finished).takeIf { finished.isNotEmpty() })
}

private fun previewCard(order: Execution, piece: PieceProgress, step: StageProgress, quantity: Quantity): PreviewCard {
    val fields =
        mutableListOf(
            PreviewField(Shown.Label.Count, Shown.Plain(quantity.toString())),
            PreviewField(Shown.Label.Product, Shown.Plain(order.productName)),
        )
    fields.addAll(step.fields)
    order.responsible(piece.pieceIndex, step.stepIndex)?.let { fields.add(PreviewField(Shown.Label.Responsible, Shown.Plain(it))) }
    return PreviewCard(OrderLabel.of(order.number), piece.name, fields)
}
