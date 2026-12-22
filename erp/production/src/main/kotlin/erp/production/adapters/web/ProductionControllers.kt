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
import erp.production.api.Execution
import erp.production.api.OrderView
import erp.production.application.BoardPreview
import erp.production.application.Correction
import erp.production.application.ExecutionService
import erp.production.application.OrderLifecycle
import erp.production.application.OrderService
import erp.production.application.ProductionVisibility
import erp.production.application.ReceiptLine
import erp.production.application.ReceiptService
import erp.production.application.ReceiptTotals
import erp.production.application.RecountRequest
import erp.production.application.RecountService
import erp.production.application.StageReportEntry
import erp.production.domain.ClosureEstimate
import erp.production.domain.RecountState
import erp.shared.kernel.Caps
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.forbidden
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
import java.math.BigDecimal
import java.util.UUID

data class CreateOrder(val productId: UUID, val version: JsonNode, val quantity: JsonNode)

/** O encerramento com a perda de cada material conferido, `{materialId, quantity}` (Economia). */
data class CloseOrder(val reason: String, val totalCost: String? = null, val materials: List<JsonNode> = emptyList())

/**
 * O custo calculado do encerramento, o custo médio de cada material, em texto decimal como o dinheiro do contrato, e o serviço
 * dos terceiros que já está no total.
 */
data class ClosureCostView(val total: Money, val unitCosts: Map<UUID, String>, val service: Money) {
    constructor(estimate: ClosureEstimate) : this(estimate.total, estimate.unitCosts.mapValues { it.value.toString() }, estimate.service)
}

/** O apontamento que o estorno desfaz. */
data class ReportReversal(val reportId: UUID)

data class CheckedKits(val quantity: JsonNode, val lost: JsonNode? = null)

/**
 * O saldo da conferência como a tela sempre o recebeu: o estoque vai como número JSON, com a escala que o razão devolve,
 * e não como o texto da `Quantity`. [missing] são os kits que a divergência aberta da OS ainda espera no saldo; nulo sem
 * divergência aberta (A2-27). [produced] é o que o roteiro da OS terminou (R2-09); [checkable], o "Por conferir" (T2-12).
 * [finishedLost] são as unidades perdidas depois do roteiro do produto, que só a OS com [finishedLossAllowed] aponta (A1).
 */
data class FinishedTotals(
    val received: Int,
    val remaining: Int,
    val stock: BigDecimal,
    val lost: Int,
    val missing: Long?,
    val estimateMissing: Boolean,
    val produced: Long,
    val checkable: Long,
    val finishedLost: Long,
    val finishedLossAllowed: Boolean,
) {
    constructor(totals: ReceiptTotals, missing: Long?) : this(
        totals.balance.received,
        totals.balance.remaining,
        totals.balance.stock.value,
        totals.balance.lost,
        missing,
        totals.balance.estimateMissing,
        totals.produced,
        totals.checkable,
        totals.finishedLost,
        totals.finishedLossAllowed,
    )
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

    /** O custo que o encerramento do intermediário calcula, para quem vê o custo das OS conferir e ajustar (dia na fábrica, A2-24). */
    @ScopedProjection
    @GetMapping("/{id}/closure-cost")
    fun closureCost(@PathVariable plant: String, @PathVariable id: UUID): ClosureCostView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, Permission.ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Permission.ORDERS_CLOSE, PlantId(plant))
        return ClosureCostView(lifecycle.closureCost(PlantId(plant), id, reading))
    }

    @ScopedProjection
    @PutMapping("/{id}/release")
    fun release(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody(required = false) input: ReleaseOrder?): OrderView {
        val actor = currentActor()
        val reading = authorizer.unitScope(actor, Permission.ORDERS_OPEN, PlantId(plant))
        authorizer.require(actor, Permission.ORDERS_RELEASE, PlantId(plant))
        val released = lifecycle.release(reading.group, PlantId(plant), id, actor, input?.withShortage == true)
        return visibility.fullOrder(PlantId(plant), reading, released)
    }
}

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class ExecutionController(private val visibility: ProductionVisibility, private val execution: ExecutionService) {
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
    ): Execution = visibility.report(currentActor(), PlantId(plant), id, requestId, input.command())

    /** Estorno do apontamento errado, no setor da etapa (dia na fábrica, A2-15), recortado como o apontamento. */
    @ScopedProjection
    @PutMapping("/{id}/report-reversals/{requestId}")
    fun reverse(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: ReportReversal,
    ): Execution = visibility.reverse(currentActor(), PlantId(plant), id, requestId, input.reportId)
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
    fun balance(access: PlantAccess, @PathVariable id: UUID): FinishedTotals =
        FinishedTotals(receipts.current(access.plant, id), recounts.missing(access.plant, id))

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
        recounts.missing(access.plant, id),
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
