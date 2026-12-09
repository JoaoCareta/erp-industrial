package erp.production.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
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
import erp.production.application.RecountRequest
import erp.production.application.RecountService
import erp.production.application.ReportReversals
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.shared.kernel.Caps
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.forbidden
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
import erp.shared.web.listOrSingle
import erp.shared.web.materialItem
import erp.shared.web.nonZeroDecimal
import erp.shared.web.positiveDecimal
import erp.shared.web.typedDecimal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.util.UUID

data class CreateOrder(val productId: UUID, val version: JsonNode, val quantity: JsonNode)

/** O encerramento com a perda de cada material conferido, `{materialId, quantity}` (Economia). */
data class CloseOrder(val reason: String, val totalCost: String? = null, val materials: List<JsonNode> = emptyList())

/** A recusa do consumo real fora do formato: negativo, texto ou número JSON. */
private const val REAL_FORMAT = "Informe o consumo real de cada material em até duas casas decimais"

/** Um item do consumo ou da perda, `{materialId, quantity}`, com a quantidade lida por [amount]. */
private fun JsonNode.material(amount: JsonNode.() -> BigDecimal) = materialItem("Informe o material e a quantidade de cada consumo")
    .let { (id, quantity) -> Consumption(id, Quantity.of(quantity.amount())) }

data class ReportInput(
    val pieceIndex: JsonNode,
    val stepIndex: JsonNode,
    val quantity: JsonNode,
    /** A lista do consumo real; o objeto único da versão anterior é o ajuste com sinal sobre o previsto de um material. */
    val consumption: JsonNode? = null,
    val lost: JsonNode? = null,
)

/** O apontamento que o estorno desfaz. */
data class ReportReversal(val reportId: UUID)

data class CheckedKits(val quantity: JsonNode, val lost: JsonNode? = null)

/**
 * O saldo da conferência como a tela sempre o recebeu: o estoque vai como número JSON, com a escala que o razão devolve,
 * e não como o texto da `Quantity`.
 */
data class FinishedTotals(val received: Int, val remaining: Int, val stock: BigDecimal, val lost: Int) {
    constructor(balance: FinishedBalance) : this(balance.received, balance.remaining, balance.stock.value, balance.lost)
}

data class Recount(val receiptId: UUID, val revision: JsonNode, val counted: JsonNode, val reason: String)

data class ReasonInput(val reason: String)

/** "Liberar mesmo assim" (composição, 5.5a): com [withShortage], a liberação reserva o disponível e grava a falta. */
data class ReleaseOrder(val withShortage: Boolean = false)

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class ProductionOrderController(
    private val orders: OrderService,
    private val lifecycle: OrderLifecycle,
    private val catalog: ProductionCatalog,
    private val authorizer: Authorizer,
    private val visibility: ProductionVisibility,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun products(access: PlantAccess): List<PublishedProduct> = catalog.products(access.group)

    @ScopedProjection
    @GetMapping
    fun list(@PathVariable plant: String, @RequestParam(required = false) after: String?): Page<OrderView> =
        visibility.orders(currentActor(), PlantId(plant), after)

    @ScopedProjection
    @GetMapping("/{id}")
    fun detail(@PathVariable plant: String, @PathVariable id: UUID): OrderView = visibility.order(currentActor(), PlantId(plant), id)

    @ScopedProjection
    @PutMapping("/{id}")
    fun create(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: CreateOrder): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, Permission.ORDERS_OPEN, PlantId(plant))
        val access = authorizer.require(actor, Permission.ORDERS_CREATE, PlantId(plant))
        val order = lifecycle.create(
            access.group,
            PlantId(plant),
            id,
            input.productId,
            input.version.integerAtLeast(1),
            input.quantity.integerAtLeast(1, "Informe de 1 a ${Caps.KITS} unidades na OS", Caps.KITS),
            actor,
        )
        return visibility.fullOrder(PlantId(plant), reading, order)
    }

    /** Encerrar um intermediário registra o custo final e exige também o campo de custos das OS. */
    @ScopedProjection
    @PutMapping("/{id}/closure")
    fun close(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: CloseOrder): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, Permission.ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Permission.ORDERS_CLOSE, PlantId(plant))
        val losses = input.materials.map {
            it.material { positiveDecimal("Informe a perda de cada material em até duas casas decimais", "Informe uma perda positiva") }
        }
        return visibility.fullOrder(
            PlantId(plant),
            reading,
            lifecycle.close(PlantId(plant), id, actor, Reason.of(input.reason), input.totalCost, reading, losses),
        )
    }

    @ScopedProjection
    @PutMapping("/{id}/release")
    fun release(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody(required = false) input: ReleaseOrder?): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, Permission.ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Permission.ORDERS_RELEASE, PlantId(plant))
        val released = lifecycle.release(PlantId(plant), id, actor, input?.withShortage == true)
        return visibility.fullOrder(PlantId(plant), reading, released)
    }
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class ExecutionController(
    private val visibility: ProductionVisibility,
    private val execution: ExecutionService,
    private val reversals: ReportReversals,
) {
    @ScopedProjection
    @GetMapping("/kanban")
    fun board(@PathVariable plant: String): List<Execution> = visibility.board(currentActor(), PlantId(plant))

    /** Quem apontou o quê no Kanban. Restrito a quem administra os acessos da fábrica. */
    @GetMapping("/reports")
    @RequiresAction(Permission.ADMIN_OPEN)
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
    ): Execution {
        val (consumption, adjustment) =
            input.consumption.listOrSingle({ it.material { typedDecimal(REAL_FORMAT) } }, { it.material { consumed() } })
        val command = StageCommand(
            input.pieceIndex.integerAtLeast(0),
            input.stepIndex.integerAtLeast(0),
            input.quantity.integerAtLeast(0),
            consumption,
            input.lost?.integerAtLeast(0) ?: 0,
            adjustment,
        )
        return visibility.report(currentActor(), PlantId(plant), id, requestId, command)
    }

    /** Estorno do apontamento errado; sem projeção, como a recontagem: unidade inteira com todos os campos. */
    @PutMapping("/{id}/report-reversals/{requestId}")
    @RequiresAction(Permission.ORDERS_OPEN, Permission.ORDERS_CORRECT)
    fun reverse(access: PlantAccess, @PathVariable id: UUID, @PathVariable requestId: UUID, @RequestBody input: ReportReversal): Execution =
        reversals.reverse(access.group, access.plant, id, requestId, input.reportId, access.actor, access.actorName)

    /** O ajuste do operador sobre a baixa automática: a perda é positiva, a sobra negativa (composição, 7.3). */
    private fun JsonNode.consumed() = nonZeroDecimal("Informe o ajuste em até duas casas decimais", "Informe um ajuste diferente de zero")
}

/** Prévia do Kanban de outra pessoa, para o administrador conferir a concessão. */
@RestController
@UnitRoutes(UnitModule.ADMINISTRATION)
class BoardPreviewController(private val visibility: ProductionVisibility) {
    @ScopedProjection
    @GetMapping("/api/units/{plant}/user-administration/people/{id}/preview")
    fun preview(@PathVariable plant: String, @PathVariable id: UUID): BoardPreview = visibility.preview(currentActor(), PlantId(plant), id)
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class ReceiptController(private val receipts: ReceiptService, private val recounts: RecountService, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping("/{id}/finished-receipts")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun balance(access: PlantAccess, @PathVariable id: UUID): FinishedTotals = FinishedTotals(receipts.current(access.plant, id))

    @ScopedProjection
    @PutMapping("/{id}/finished-receipts/{requestId}")
    @RequiresAction(Permission.ORDERS_OPEN, Permission.ORDERS_RECEIVE)
    fun receive(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: CheckedKits,
    ): FinishedTotals = FinishedTotals(
        receipts.receive(
            access.plant,
            id,
            requestId,
            input.quantity.integerAtLeast(0),
            input.lost?.integerAtLeast(0) ?: 0,
            access.actor,
            access.actorName,
        ),
    )

    @ScopedProjection
    @GetMapping("/{id}/receipt-lines")
    fun lines(@PathVariable plant: String, @PathVariable id: UUID): List<ReceiptLine> =
        receipts.lines(PlantId(plant), id, authorizer.unitScope(currentActor(), Permission.ORDERS_OPEN, PlantId(plant)))

    @GetMapping("/corrections")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun history(
        access: PlantAccess,
        @RequestParam(required = false) order: UUID?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) after: String?,
    ): Page<Correction> = recounts.history(access.plant, order, state?.let(RecountState::parse), after)

    @PutMapping("/{id}/corrections/{key}")
    @RequiresAction(Permission.ORDERS_OPEN, Permission.ORDERS_CORRECT)
    fun recount(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: Recount): Correction {
        val counted = body.counted.integerAtLeast(0)
        val revision = body.revision.integerAtLeast(0)
        return recounts.recount(
            access.plant,
            id,
            key,
            RecountRequest(body.receiptId, revision, counted, Reason.of(body.reason)),
            access.actor,
        )
    }

    @PutMapping("/{id}/corrections/{key}/resolution")
    @RequiresAction(Permission.ORDERS_OPEN, Permission.ORDERS_CORRECT)
    fun resolve(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody body: ReasonInput): Correction =
        recounts.resolve(access.plant, id, key, Reason.of(body.reason), access.actor)
}
