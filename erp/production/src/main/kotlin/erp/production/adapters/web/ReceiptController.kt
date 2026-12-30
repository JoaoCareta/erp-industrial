package erp.production.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.Correction
import erp.production.application.ReceiptLine
import erp.production.application.ReceiptQuery
import erp.production.application.ReceiptService
import erp.production.application.ReceiptTotals
import erp.production.application.RecountQuery
import erp.production.application.RecountRequest
import erp.production.application.RecountService
import erp.production.application.SignedRequest
import erp.production.domain.RecountState
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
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

data class CheckedKits(val quantity: JsonNode, val lost: JsonNode? = null)

/**
 * O saldo da conferência como a tela sempre o recebeu: o estoque vai como número JSON, com a escala que o razão devolve,
 * e não como o texto da `Quantity`. [missing] são os kits que a divergência aberta da OS ainda espera no saldo; nulo sem
 * divergência aberta. [produced] é o que a OS terminou; [checkable], o "Por conferir".
 * [finishedLost] são as unidades perdidas depois do roteiro do produto, que só a OS com [finishedLossAllowed] aponta, e
 * [partnerLost], as que se perderam no terceiro que as montou.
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
    val partnerLost: Long,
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
        totals.partnerLost,
    )
}

data class Recount(val receiptId: UUID, val revision: JsonNode, val counted: JsonNode, val reason: String)

data class ReasonInput(val reason: String)

@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class ReceiptController(
    private val receipts: ReceiptService,
    private val receiptQuery: ReceiptQuery,
    private val recounts: RecountService,
    private val recountQuery: RecountQuery,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping("/{id}/finished-receipts")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun balance(access: PlantAccess, @PathVariable id: UUID): FinishedTotals =
        FinishedTotals(receiptQuery.current(access.plant, id), recountQuery.missing(access.plant, id))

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
            SignedRequest(requestId, access.actor, access.actorName),
            input.quantity.integerAtLeast(0),
            input.lost?.integerAtLeast(0) ?: 0,
        ),
        recountQuery.missing(access.plant, id),
    )

    @ScopedProjection
    @GetMapping("/{id}/receipt-lines")
    fun lines(@PathVariable plant: String, @PathVariable id: UUID): List<ReceiptLine> =
        receiptQuery.lines(PlantId(plant), id, authorizer.unitScope(currentActor(), Permission.ORDERS_OPEN, PlantId(plant)))

    @GetMapping("/corrections")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun history(
        access: PlantAccess,
        @RequestParam(required = false) order: UUID?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) after: String?,
    ): Page<Correction> = recountQuery.history(access.plant, order, state?.let(RecountState::parse), after)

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
