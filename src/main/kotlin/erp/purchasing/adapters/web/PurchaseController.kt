package erp.purchasing.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.purchasing.application.PurchaseService
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseOrder
import erp.purchasing.domain.PurchaseSummary
import erp.shared.web.materialQuantity
import erp.stock.api.StockMaterial
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.time.LocalDate
import java.util.UUID

data class PurchaseInput(
    val materialId: UUID,
    val unitId: UUID,
    val quantity: JsonNode,
    val amount: String,
    val date: LocalDate,
    val supplier: String,
)

@RestController
@RequestMapping("/api/units/{plant}/purchases")
class PurchaseController(private val purchases: PurchaseService, private val authorizer: Authorizer, private val json: ObjectMapper) {
    /** Sem o campo de preços, cada compra segue sem o membro `amount`. */
    @ScopedProjection
    @GetMapping
    @RequiresAction(Actions.PURCHASES_READ)
    fun history(access: PlantAccess): List<ObjectNode> {
        val prices = purchases.showsPrices(scope(access))
        return purchases.history(access.plant.value).map { purchase ->
            json.valueToTree<ObjectNode>(purchase).apply { if (!prices) remove("amount") }
        }
    }

    @ScopedProjection
    @GetMapping("/materials")
    @RequiresAction(Actions.PURCHASES_READ)
    fun materials(access: PlantAccess): List<StockMaterial> = purchases.materials(access.group, access.plant.value)

    @ScopedProjection
    @GetMapping("/summary")
    @RequiresAction(Actions.PURCHASES_READ)
    fun summary(
        access: PlantAccess,
        @RequestParam materialId: UUID,
        @RequestParam(required = false) from: LocalDate?,
        @RequestParam(required = false) until: LocalDate?,
        @RequestParam(required = false) supplier: String?,
    ): PurchaseSummary = purchases.summary(access.plant.value, materialId, from, until, supplier, scope(access))

    @PutMapping("/{id}")
    @RequiresAction(Actions.PURCHASES_READ, Actions.PURCHASES_WRITE)
    fun record(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: PurchaseInput): Purchase {
        val order = PurchaseOrder.of(
            id,
            input.materialId,
            input.unitId,
            input.quantity.materialQuantity(),
            input.amount,
            input.date,
            input.supplier,
        )
        return purchases.record(access.group, access.plant.value, order, access.actor)
    }

    @PutMapping("/{id}/reversal")
    @RequiresAction(Actions.PURCHASES_READ, Actions.PURCHASES_WRITE)
    fun reverse(access: PlantAccess, @PathVariable id: UUID): Purchase =
        purchases.reverse(access.group, access.plant.value, id, access.actor)

    private fun scope(access: PlantAccess) = authorizer.unitScope(access.actor, Actions.PURCHASES_READ, access.plant)
}
