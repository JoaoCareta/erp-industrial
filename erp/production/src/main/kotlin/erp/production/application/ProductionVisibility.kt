package erp.production.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PersonScopes
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.production.api.BoardFinances
import erp.production.api.Execution
import erp.production.api.OrderLabel
import erp.production.api.OrderView
import erp.production.api.PieceProgress
import erp.production.api.PreviewField
import erp.production.api.ProtectedField
import erp.production.api.StageLocator
import erp.production.api.StageProgress
import erp.production.api.StageSectors
import erp.production.domain.StageCommand
import erp.production.domain.StageProjection
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.Keyed
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.forbidden
import erp.shared.kernel.keyed
import erp.shared.kernel.notFound
import erp.shared.kernel.pageCursor
import org.springframework.stereotype.Service
import java.util.UUID

data class BoardPreview(val available: Boolean, val lanes: List<PreviewLane>)

data class PreviewLane(val name: String, val cards: List<PreviewCard>)

data class PreviewCard(val order: String, val label: String, val fields: List<PreviewField>)

/**
 * Tela de produção: a chave da rota, as permissões de consultar e apontar e os campos protegidos que ela tem. O apontamento
 * só existe no Kanban: a tela de Ordens não tem permissão de apontar.
 */
enum class ProductionView(
    override val key: String,
    val open: Permission,
    val report: Permission?,
    val fields: Map<ProtectedField, Permission>,
) : Keyed {
    ORDERS(
        "orders",
        Permission.ORDERS_OPEN,
        null,
        mapOf(ProtectedField.COSTS to Permission.ORDERS_COSTS, ProtectedField.PEOPLE to Permission.ORDERS_PEOPLE),
    ),
    BOARD(
        "board",
        Permission.BOARD_OPEN,
        Permission.BOARD_REPORT,
        mapOf(
            ProtectedField.COSTS to Permission.BOARD_COSTS,
            ProtectedField.PRICES to Permission.BOARD_PRICES,
            ProtectedField.MARGIN to Permission.BOARD_MARGIN,
            ProtectedField.PEOPLE to Permission.BOARD_PEOPLE,
        ),
    ),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String): ProductionView = ensureNotNull(keyed<ProductionView>(text)) { "Tela de produção desconhecida" }
    }
}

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
) : StageLocator {
    override fun sectors(plant: PlantId) = StageSectors(plantSectors.sectors(plant).map { it.id to it.name })

    override fun reportStages(plant: PlantId, reports: Collection<Pair<UUID, UUID>>) =
        if (reports.isEmpty()) emptyMap() else stageReports.stageNames(plant, reports)

    fun projection(plant: PlantId, scope: RecordScope, view: ProductionView, write: RecordScope? = null) = StageProjection(
        sectors(plant),
        scope.unrestricted,
        scope::allows,
        { field, sector -> view.fields[field]?.let { scope.allowsField(it, sector) } == true },
        write?.let { grant -> { sector -> grant.unrestricted || sector != null && grant.allows(sector) } },
    )

    /** Projeção de uma OS depois que o chamador exigiu a fábrica inteira em [reading]. */
    fun fullOrder(plant: PlantId, reading: RecordScope, order: OrderView) =
        projection(plant, reading, ProductionView.ORDERS).fullOrder(order)

    /** Uma página pode vir com menos itens que o tamanho: o filtro de setores esconde as OS fora do alcance. */
    fun orders(actor: Actor, plant: PlantId, cursor: String?): Page<OrderView> {
        val filter = projection(plant, authorizer.scope(actor, ProductionView.ORDERS.open, plant), ProductionView.ORDERS)
        val after = pageCursor(cursor, 1) { it[0].toLong() }
        return Page.of(orders.page(plant, after, Page.SIZE + 1)) { listOf(it.number) }.map { it.mapNotNull(filter::order) }
    }

    fun order(actor: Actor, plant: PlantId, id: UUID): OrderView {
        val filter = projection(plant, authorizer.scope(actor, ProductionView.ORDERS.open, plant), ProductionView.ORDERS)
        return filter.order(orders.get(plant, id)) ?: unavailableOrder()
    }

    fun board(actor: Actor, plant: PlantId): List<Execution> {
        val filter = projection(plant, authorizer.scope(actor, ProductionView.BOARD.open, plant), ProductionView.BOARD)
        return board(plant, filter, execution.board(plant))
    }

    fun execution(actor: Actor, plant: PlantId, id: UUID, screen: String): Execution {
        val view = ProductionView.parse(screen)
        val reading = authorizer.scope(actor, view.open, plant)
        val filter = projection(plant, reading, view, view.report?.let { authorizer.availableScope(actor, it, plant) })
        if (filter.order(orders.get(plant, id)) == null) unavailableOrder()
        return execution(plant, filter, view, execution.detail(plant, id)) ?: unavailableOrder()
    }

    /** Quem alcança só alguns setores aponta somente nas etapas desses setores, sem consumo de material da OS inteira. */
    fun report(actor: Actor, plant: PlantId, id: UUID, request: UUID, command: StageCommand): Execution {
        val view = ProductionView.BOARD
        val reading = authorizer.scope(actor, view.open, plant)
        val writing = authorizer.scope(actor, Permission.BOARD_REPORT, plant)
        val filter = projection(plant, reading, view, writing)
        val order = orders.get(plant, id)
        if (filter.order(order) == null) unavailableOrder()
        val whole = reading.unrestricted && writing.unrestricted
        val stage = order.pieces.getOrNull(command.pieceIndex)?.steps?.getOrNull(command.stepIndex)
            ?: if (whole) throw DomainError.Invalid("Etapa ausente no roteiro da peça") else forbidden()
        val sector = filter.sector(stage)
        val outsideSector = !writing.unrestricted && !filter.inSector(stage) { writing.allows(it) }
        if (!filter.permits(stage) || outsideSector) forbidden()
        if (command.consumption != null && !whole) forbidden()
        val actorName = authorizer.require(actor, Permission.BOARD_REPORT, plant, sector).actorName
        val result = execution.report(plant, id, request, command, actor, actorName)
        return execution(plant, filter, view, result) ?: unavailableOrder()
    }

    /** A prévia usa a concessão real da pessoa e o mesmo trabalho projetado do Kanban. */
    fun preview(actor: Actor, plant: PlantId, person: UUID): BoardPreview {
        people.requireAdministrator(actor, plant)
        val scope = people.scopeOf(plant, person, ProductionView.BOARD.open)
        if (!scope.granted) return BoardPreview(false, emptyList())
        val lanes = linkedMapOf<String, MutableList<PreviewCard>>()
        val finished = mutableListOf<PreviewCard>()
        for (order in board(plant, projection(plant, scope, ProductionView.BOARD), execution.board(plant))) {
            collectPreview(order, lanes, finished)
        }
        val done = if (finished.isEmpty()) emptyList() else listOf(PreviewLane("Concluído", finished))
        return BoardPreview(true, lanes.map { PreviewLane(it.key, it.value) } + done)
    }

    private fun collectPreview(order: Execution, lanes: MutableMap<String, MutableList<PreviewCard>>, finished: MutableList<PreviewCard>) {
        for (piece in order.pieces) {
            for (step in piece.steps) {
                val cards = lanes.getOrPut(step.name) { mutableListOf() }
                if (step.available != "0") cards.add(previewCard(order, piece, step, step.available))
                if (step == piece.steps.last() && piece.includesLastStep != false && step.completed != "0") {
                    finished.add(previewCard(order, piece, step, step.completed))
                }
            }
        }
    }

    private fun previewCard(order: Execution, piece: PieceProgress, step: StageProgress, quantity: String): PreviewCard {
        val fields =
            mutableListOf(
                PreviewField("Quantidade", Shown.Plain(quantity)),
                PreviewField("Produto", Shown.Plain(order.productName)),
            )
        fields.addAll(step.fields)
        order.reports.firstOrNull { it.pieceIndex == piece.pieceIndex && it.stepIndex == step.stepIndex }
            ?.actor?.let { fields.add(PreviewField("Responsável", Shown.Plain(it))) }
        return PreviewCard(OrderLabel.of(order.number), piece.name, fields)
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
                                        filter.allowsField(it.field, step.name)
                                    }.map { PreviewField(it.label, it.value) },
                                )
                            },
                        )
                    },
                )
            }
        }
    }

    private fun execution(plant: PlantId, filter: StageProjection, view: ProductionView, order: Execution): Execution? =
        if (view == ProductionView.BOARD) board(plant, filter, listOf(order)).singleOrNull() else filter.execution(order)

    private fun unavailableOrder(): Nothing = notFound("OS ausente nesta unidade")

    private companion object {
        val FINANCIAL_FIELDS = listOf(ProtectedField.COSTS, ProtectedField.PRICES, ProtectedField.MARGIN)
    }
}
