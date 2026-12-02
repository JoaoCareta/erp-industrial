package erp.production.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedProduct
import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.FinishedBalance
import erp.production.api.OrderView
import erp.production.application.Correction
import erp.production.application.ExecutionService
import erp.production.application.OrderService
import erp.production.application.ReceiptLine
import erp.production.application.ReceiptService
import erp.production.application.RecountService
import erp.production.domain.StageCommand
import erp.shared.kernel.Reason
import erp.shared.kernel.plain
import erp.shared.web.integerAtLeast
import erp.shared.web.positiveDecimal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

data class CreateOrder(val productId: UUID, val version: JsonNode, val quantity: JsonNode)

data class CloseOrder(val reason: String, val totalCost: String? = null)

data class ActualMaterial(val materialId: UUID, val quantity: JsonNode)

data class ReportInput(val pieceIndex: JsonNode, val stepIndex: JsonNode, val quantity: JsonNode, val consumption: ActualMaterial? = null)

data class CheckedKits(val quantity: JsonNode, val lost: JsonNode? = null)

data class Recount(val receiptId: UUID, val revision: JsonNode, val counted: JsonNode, val reason: String)

data class ReasonInput(val reason: String)

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ProductionOrderController(
    private val orders: OrderService,
    private val catalog: ProductionCatalog,
    private val authorizer: Authorizer,
) {
    @GetMapping("/products")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun products(access: PlantAccess): List<PublishedProduct> = catalog.products(access.group)

    @GetMapping
    @RequiresAction(Actions.PRODUCTION_READ)
    fun list(access: PlantAccess): List<OrderView> = orders.list(access.plant.value)

    @GetMapping("/{id}")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun detail(access: PlantAccess, @PathVariable id: UUID): OrderView = orders.get(access.plant.value, id)

    @PutMapping("/{id}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CREATE)
    fun create(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: CreateOrder): OrderView = orders.create(
        access.group,
        access.plant.value,
        id,
        input.productId,
        input.version.integerAtLeast(1),
        input.quantity.integerAtLeast(1),
        access.actor,
    )

    /** Encerrar um intermediário registra o custo final e exige também acesso a Custos. */
    @PutMapping("/{id}/closure")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CLOSE)
    fun close(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: CloseOrder): OrderView {
        if (orders.get(access.plant.value, id).output != null) authorizer.require(access.actor, Actions.COSTS_READ, access.plant)
        return orders.close(access.plant.value, id, access.actor, Reason.of(input.reason), input.totalCost)
    }

    @PutMapping("/{id}/release")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_RELEASE)
    fun release(access: PlantAccess, @PathVariable id: UUID): OrderView = orders.release(access.plant.value, id, access.actor)
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ExecutionController(private val execution: ExecutionService) {
    @GetMapping("/kanban")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun board(access: PlantAccess): List<Execution> = execution.board(access.plant.value)

    @GetMapping("/{id}/execution")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun detail(access: PlantAccess, @PathVariable id: UUID): Execution = execution.detail(access.plant.value, id)

    @PutMapping("/{id}/reports/{requestId}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_REPORT)
    fun report(access: PlantAccess, @PathVariable id: UUID, @PathVariable requestId: UUID, @RequestBody input: ReportInput): Execution {
        val consumption = input.consumption?.let { Consumption(it.materialId, it.quantity.consumed().plain()) }
        val command = StageCommand(
            input.pieceIndex.integerAtLeast(0),
            input.stepIndex.integerAtLeast(0),
            input.quantity.integerAtLeast(1),
            consumption,
        )
        return execution.report(access.plant.value, id, requestId, command, access.actor, access.actorName)
    }

    private fun JsonNode.consumed() = positiveDecimal("Informe o consumo em até seis casas decimais", "Informe um consumo positivo")
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
class ReceiptController(private val receipts: ReceiptService, private val recounts: RecountService) {
    @GetMapping("/{id}/finished-receipts")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun balance(access: PlantAccess, @PathVariable id: UUID): FinishedBalance = receipts.current(access.plant.value, id)

    @PutMapping("/{id}/finished-receipts/{requestId}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_RECEIVE)
    fun receive(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: CheckedKits,
    ): FinishedBalance = receipts.receive(
        access.plant.value,
        id,
        requestId,
        input.quantity.integerAtLeast(0),
        input.lost?.integerAtLeast(0) ?: 0,
        access.actor,
        access.actorName,
    )

    @GetMapping("/{id}/receipt-lines")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun lines(access: PlantAccess, @PathVariable id: UUID): List<ReceiptLine> = recounts.lines(access.plant.value, id)

    @GetMapping("/corrections")
    @RequiresAction(Actions.PRODUCTION_READ)
    fun history(access: PlantAccess): List<Correction> = recounts.history(access.plant.value)

    @PutMapping("/{id}/corrections/{key}")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CORRECT)
    fun recount(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: Recount): Correction {
        val counted = body.counted.integerAtLeast(0)
        val revision = body.revision.integerAtLeast(0)
        return recounts.recount(access.plant.value, id, key, body.receiptId, revision, counted, Reason.of(body.reason), access.actor)
    }

    @PutMapping("/{id}/corrections/{key}/resolution")
    @RequiresAction(Actions.PRODUCTION_READ, Actions.PRODUCTION_CORRECT)
    fun resolve(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: ReasonInput): Correction =
        recounts.resolve(access.plant.value, id, key, Reason.of(body.reason), access.actor)
}
