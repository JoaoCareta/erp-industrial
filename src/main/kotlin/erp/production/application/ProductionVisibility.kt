package erp.production.application

import erp.access.api.Authorizer
import erp.access.api.PersonScopes
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.production.api.BoardFinances
import erp.production.api.Execution
import erp.production.api.OrderView
import erp.production.api.PreviewField
import erp.production.api.StageLocator
import erp.production.api.StageSectors
import erp.production.domain.StageCommand
import erp.production.domain.StageProjection
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensure
import erp.shared.kernel.forbidden
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import java.util.UUID

private const val ORDER_NUMBER_DIGITS = 4

data class BoardPreview(val available: Boolean, val lanes: List<PreviewLane>)

data class PreviewLane(val name: String, val cards: List<PreviewCard>)

data class PreviewCard(val order: String, val label: String, val fields: List<PreviewField>)

/**
 * Leituras e apontamentos recortados pelo escopo de cada pessoa. A tela (`orders` para OS, `board` para o Kanban)
 * define as ações `<tela>.open` e `<tela>.report` e os campos protegidos `<tela>.data.<campo>`.
 */
@Service
class ProductionVisibility(
    private val plantSectors: PlantSectors,
    private val finances: BoardFinances,
    private val stageReports: StageReports,
    private val authorizer: Authorizer,
    private val people: PersonScopes,
    private val orders: OrderService,
    private val execution: ExecutionService,
) : StageLocator {
    override fun sectors(plant: PlantId) = StageSectors(plantSectors.sectors(plant).map { it.id to it.name })

    override fun reportStages(plant: PlantId, reports: Collection<Pair<UUID, UUID>>) =
        if (reports.isEmpty()) emptyMap() else stageReports.stageNames(plant, reports)

    fun projection(plant: PlantId, scope: RecordScope, module: String, write: RecordScope? = null) = StageProjection(
        sectors(plant),
        scope.unrestricted,
        scope::allows,
        { field, sector -> scope.allowsField("$module.data.$field", sector) },
        write?.let { grant -> { sector -> grant.unrestricted || sector != null && grant.allows(sector) } },
    )

    /** Projeção de uma OS depois que o chamador exigiu a fábrica inteira em [reading]. */
    fun fullOrder(plant: PlantId, reading: RecordScope, order: OrderView) = projection(plant, reading, ORDERS).fullOrder(order)

    fun orders(actor: Actor, plant: PlantId): List<OrderView> {
        val filter = projection(plant, authorizer.scope(actor, "$ORDERS.open", plant), ORDERS)
        return orders.list(plant).mapNotNull(filter::order)
    }

    fun order(actor: Actor, plant: PlantId, id: UUID): OrderView {
        val filter = projection(plant, authorizer.scope(actor, "$ORDERS.open", plant), ORDERS)
        return filter.order(orders.get(plant, id)) ?: unavailableOrder()
    }

    fun board(actor: Actor, plant: PlantId): List<Execution> {
        val filter = projection(plant, authorizer.scope(actor, "$BOARD.open", plant), BOARD)
        return board(plant, filter, execution.board(plant))
    }

    fun execution(actor: Actor, plant: PlantId, id: UUID, view: String): Execution {
        ensure(view == BOARD || view == ORDERS) { "Tela de produção desconhecida" }
        val reading = authorizer.scope(actor, "$view.open", plant)
        val filter = projection(plant, reading, view, authorizer.availableScope(actor, "$view.report", plant))
        if (filter.order(orders.get(plant, id)) == null) unavailableOrder()
        return execution(plant, filter, view, execution.detail(plant, id)) ?: unavailableOrder()
    }

    /** Quem alcança só alguns setores aponta somente nas etapas desses setores, sem consumo de material da OS inteira. */
    fun report(actor: Actor, plant: PlantId, id: UUID, request: UUID, command: StageCommand, view: String): Execution {
        ensure(view == BOARD || view == ORDERS) { "Tela de produção desconhecida" }
        val reading = authorizer.scope(actor, "$view.open", plant)
        val writing = authorizer.scope(actor, "$view.report", plant)
        val filter = projection(plant, reading, view, writing)
        val order = orders.get(plant, id)
        if (filter.order(order) == null) unavailableOrder()
        val whole = reading.unrestricted && writing.unrestricted
        val stage = order.pieces.getOrNull(command.pieceIndex)?.steps?.getOrNull(command.stepIndex)
            ?: if (whole) throw DomainError.Invalid("Etapa ausente no roteiro da peça") else forbidden()
        val sector = filter.sector(stage)
        val outsideSector = !writing.unrestricted && (sector == null || !writing.allows(sector))
        if (!filter.permits(stage) || outsideSector) forbidden()
        if (command.consumption != null && !whole) forbidden()
        val actorName = authorizer.require(actor, "$view.report", plant, sector).actorName
        val result = execution.report(plant, id, request, command, actor, actorName)
        return execution(plant, filter, view, result) ?: unavailableOrder()
    }

    /** A prévia usa a concessão real da pessoa e o mesmo trabalho projetado do Kanban. */
    fun preview(actor: Actor, plant: PlantId, person: UUID): BoardPreview {
        people.requireAdministrator(actor, plant)
        val scope = people.scopeOf(plant, person, "$BOARD.open")
        if (!scope.granted) return BoardPreview(false, emptyList())
        val lanes = linkedMapOf<String, MutableList<PreviewCard>>()
        val finished = mutableListOf<PreviewCard>()
        for (order in board(plant, projection(plant, scope, BOARD), execution.board(plant))) {
            for (piece in order.pieces) {
                for (step in piece.steps) {
                    fun card(quantity: String): PreviewCard {
                        val fields = mutableListOf(PreviewField("Quantidade", quantity), PreviewField("Produto", order.productName))
                        fields.addAll(step.fields)
                        order.reports.firstOrNull { it.pieceIndex == piece.pieceIndex && it.stepIndex == step.stepIndex }
                            ?.actor?.let { fields.add(PreviewField("Responsável", it)) }
                        return PreviewCard("OS-" + order.number.toString().padStart(ORDER_NUMBER_DIGITS, '0'), piece.name, fields)
                    }
                    val cards = lanes.getOrPut(step.name) { mutableListOf() }
                    if (step.available != "0") cards.add(card(step.available))
                    if (step == piece.steps.last() && piece.includesLastStep != false && step.completed != "0") {
                        finished.add(card(step.completed))
                    }
                }
            }
        }
        val done = if (finished.isEmpty()) emptyList() else listOf(PreviewLane("Concluído", finished))
        return BoardPreview(true, lanes.map { PreviewLane(it.key, it.value) } + done)
    }

    /** Valores financeiros entram nos cartões das etapas cujo setor libera o campo correspondente. */
    private fun board(plant: PlantId, filter: StageProjection, work: List<Execution>): List<Execution> {
        val visible = work.mapNotNull(filter::execution)
        val requested = visible.filter { order ->
            order.pieces.any { piece -> piece.steps.any { stage -> FINANCIAL_FIELDS.any { filter.allowsField(it, stage.name) } } }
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
                                        filter.allowsField(it.permission, step.name)
                                    }.map { PreviewField(it.label, it.value) },
                                )
                            },
                        )
                    },
                )
            }
        }
    }

    private fun execution(plant: PlantId, filter: StageProjection, view: String, order: Execution): Execution? =
        if (view == BOARD) board(plant, filter, listOf(order)).singleOrNull() else filter.execution(order)

    private fun unavailableOrder(): Nothing = notFound("OS ausente nesta unidade")

    private companion object {
        const val ORDERS = "orders"
        const val BOARD = "board"
        val FINANCIAL_FIELDS = listOf("costs", "prices", "margin")
    }
}
