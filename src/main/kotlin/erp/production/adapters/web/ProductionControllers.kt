package erp.production.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedProduct
import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.FinishedBalance
import erp.production.api.OrderView
import erp.production.api.StageReportEntry
import erp.production.application.BoardPreview
import erp.production.application.Correction
import erp.production.application.ExecutionService
import erp.production.application.OrderLifecycle
import erp.production.application.OrderService
import erp.production.application.ProductionVisibility
import erp.production.application.ReceiptLine
import erp.production.application.ReceiptService
import erp.production.application.RecountService
import erp.production.domain.StageCommand
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.forbidden
import erp.shared.kernel.plain
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
import erp.shared.web.positiveDecimal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

data class CreateOrder(val productId: UUID, val version: JsonNode, val quantity: JsonNode)

data class CloseOrder(val reason: String, val totalCost: String? = null)

data class ActualMaterial(val materialId: UUID, val quantity: JsonNode)

data class ReportInput(
    val pieceIndex: JsonNode,
    val stepIndex: JsonNode,
    val quantity: JsonNode,
    val consumption: ActualMaterial? = null,
    val lost: JsonNode? = null,
)

data class CheckedKits(val quantity: JsonNode, val lost: JsonNode? = null)

data class Recount(val receiptId: UUID, val revision: JsonNode, val counted: JsonNode, val reason: String)

data class ReasonInput(val reason: String)

private const val ORDERS_OPEN = "orders.open"

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ProductionOrderController(
    private val orders: OrderService,
    private val lifecycle: OrderLifecycle,
    private val catalog: ProductionCatalog,
    private val authorizer: Authorizer,
    private val visibility: ProductionVisibility,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun products(access: PlantAccess): List<PublishedProduct> = catalog.products(access.group)

    @ScopedProjection
    @GetMapping
    fun list(@PathVariable plant: String): List<OrderView> = visibility.orders(currentActor(), PlantId(plant))

    @ScopedProjection
    @GetMapping("/{id}")
    fun detail(@PathVariable plant: String, @PathVariable id: UUID): OrderView = visibility.order(currentActor(), PlantId(plant), id)

    @ScopedProjection
    @PutMapping("/{id}")
    fun create(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: CreateOrder): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, ORDERS_OPEN, PlantId(plant))
        val access = authorizer.require(actor, Actions.PRODUCTION_CREATE, PlantId(plant))
        val order = lifecycle.create(
            access.group,
            PlantId(plant),
            id,
            input.productId,
            input.version.integerAtLeast(1),
            input.quantity.integerAtLeast(1),
            actor,
        )
        return visibility.fullOrder(PlantId(plant), reading, order)
    }

    /** Encerrar um intermediário registra o custo final e exige também o campo de custos das OS. */
    @ScopedProjection
    @PutMapping("/{id}/closure")
    fun close(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: CloseOrder): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Actions.PRODUCTION_CLOSE, PlantId(plant))
        if (orders.get(PlantId(plant), id).output != null && !reading.allowsField("orders.data.costs")) forbidden()
        return visibility.fullOrder(
            PlantId(plant),
            reading,
            lifecycle.close(PlantId(plant), id, actor, Reason.of(input.reason), input.totalCost),
        )
    }

    @ScopedProjection
    @PutMapping("/{id}/release")
    fun release(@PathVariable plant: String, @PathVariable id: UUID): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Actions.PRODUCTION_RELEASE, PlantId(plant))
        return visibility.fullOrder(PlantId(plant), reading, lifecycle.release(PlantId(plant), id, actor))
    }
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ExecutionController(private val visibility: ProductionVisibility, private val execution: ExecutionService) {
    @ScopedProjection
    @GetMapping("/kanban")
    fun board(@PathVariable plant: String): List<Execution> = visibility.board(currentActor(), PlantId(plant))

    /** Quem apontou o quê no Kanban. Restrito a quem administra os acessos da fábrica. */
    @GetMapping("/reports")
    @RequiresAction(Actions.ACCESS_OPERATIONS)
    fun history(access: PlantAccess): List<StageReportEntry> = execution.history(access.plant)

    @ScopedProjection
    @GetMapping("/{id}/execution")
    fun detail(@PathVariable plant: String, @PathVariable id: UUID, @RequestParam(defaultValue = "orders") view: String): Execution =
        visibility.execution(currentActor(), PlantId(plant), id, view)

    @ScopedProjection
    @PutMapping("/{id}/reports/{requestId}")
    fun report(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: ReportInput,
        @RequestParam(defaultValue = "board") view: String,
    ): Execution {
        val consumption = input.consumption?.let { Consumption(it.materialId, it.quantity.consumed().plain()) }
        val command = StageCommand(
            input.pieceIndex.integerAtLeast(0),
            input.stepIndex.integerAtLeast(0),
            input.quantity.integerAtLeast(0),
            consumption,
            input.lost?.integerAtLeast(0) ?: 0,
        )
        return visibility.report(currentActor(), PlantId(plant), id, requestId, command, view)
    }

    private fun JsonNode.consumed() = positiveDecimal("Informe o consumo em até seis casas decimais", "Informe um consumo positivo")
}

/** Prévia do Kanban de outra pessoa, para o administrador conferir a concessão. */
@RestController
class BoardPreviewController(private val visibility: ProductionVisibility) {
    @ScopedProjection
    @GetMapping("/api/units/{plant}/user-administration/people/{id}/preview")
    fun preview(@PathVariable plant: String, @PathVariable id: UUID): BoardPreview = visibility.preview(currentActor(), PlantId(plant), id)
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ReceiptController(private val receipts: ReceiptService, private val recounts: RecountService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping("/{id}/finished-receipts")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun balance(access: PlantAccess, @PathVariable id: UUID): FinishedBalance = receipts.current(access.plant, id)

    @ScopedProjection
    @PutMapping("/{id}/finished-receipts/{requestId}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_RECEIVE)
    fun receive(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: CheckedKits,
    ): FinishedBalance = receipts.receive(
        access.plant,
        id,
        requestId,
        input.quantity.integerAtLeast(0),
        input.lost?.integerAtLeast(0) ?: 0,
        access.actor,
        access.actorName,
    )

    @ScopedProjection
    @GetMapping("/{id}/receipt-lines")
    fun lines(@PathVariable plant: String, @PathVariable id: UUID): List<ReceiptLine> =
        recounts.lines(PlantId(plant), id, authorizer.unitScope(currentActor(), ORDERS_OPEN, PlantId(plant)))

    @GetMapping("/corrections")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun history(access: PlantAccess): List<Correction> = recounts.history(access.plant)

    @PutMapping("/{id}/corrections/{key}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CORRECT)
    fun recount(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: Recount): Correction {
        val counted = body.counted.integerAtLeast(0)
        val revision = body.revision.integerAtLeast(0)
        return recounts.recount(access.plant, id, key, body.receiptId, revision, counted, Reason.of(body.reason), access.actor)
    }

    @PutMapping("/{id}/corrections/{key}/resolution")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CORRECT)
    fun resolve(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: ReasonInput): Correction =
        recounts.resolve(access.plant, id, key, Reason.of(body.reason), access.actor)
}
