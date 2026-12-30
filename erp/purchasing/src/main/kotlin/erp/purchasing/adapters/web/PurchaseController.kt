package erp.purchasing.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.purchasing.application.MaterialPriceQuery
import erp.purchasing.application.MaterialPriceService
import erp.purchasing.application.PurchasableMaterials
import erp.purchasing.application.PurchaseQuery
import erp.purchasing.application.PurchaseService
import erp.purchasing.domain.MaterialPrice
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseOrder
import erp.purchasing.domain.PurchasePeriod
import erp.purchasing.domain.PurchaseState
import erp.purchasing.domain.PurchaseSummary
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Page
import erp.shared.kernel.Search
import erp.shared.kernel.Text
import erp.shared.web.decimalText
import erp.shared.web.materialQuantity
import erp.stock.api.PriceInUse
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

/** Os filtros do histórico, lidos dos parâmetros da URL; cada um só filtra quando vem. */
data class PurchaseFilter(
    val id: UUID? = null,
    val materialId: UUID? = null,
    val supplier: String? = null,
    val from: LocalDate? = null,
    val until: LocalDate? = null,
    val state: String? = null,
) {
    fun query() = PurchaseQuery(id, materialId, Search.of(supplier), from, until, state?.let(PurchaseState::parse))
}

/** Preço em texto decimal (`35.90`), por [unitId]; número JSON é recusado, como nos valores das compras. */
data class MaterialPriceInput(val unitId: UUID, val unitPrice: JsonNode)

@RestController
@RequestMapping("/api/units/{plant}/purchases")
@UnitRoutes(UnitModule.PURCHASES)
class PurchaseController(
    private val purchases: PurchaseService,
    private val purchasable: PurchasableMaterials,
    private val prices: MaterialPriceService,
    private val pricesInUse: MaterialPriceQuery,
    private val authorizer: Authorizer,
    private val json: ObjectMapper,
    private val calendar: PlantDirectory,
) {
    /** Os membros do JSON da compra que mostram cada campo protegido de Compras: o nome sai da propriedade e muda com ela. */
    private val members = mapOf(Permission.PURCHASES_PRICES to listOf(Purchase::amount.name, Purchase::unitPrice.name))

    /** Sem o campo de preços, cada compra segue sem os membros `amount` e `unitPrice`. */
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.PURCHASES_OPEN)
    fun history(access: PlantAccess, filter: PurchaseFilter, @RequestParam(required = false) after: String?): Page<ObjectNode> {
        val hidden = purchases.hiddenFields(scope(access)).flatMap { members.getValue(it) }
        // A compra é a entrada do Estoque: o nome de quem a registrou segue o campo de pessoas de lá.
        val people = authorizer.availableScope(access.actor, Permission.STOCK_OPEN, access.plant).shows(Permission.STOCK_PEOPLE)
        return purchases.history(access.plant, filter.query(), after, people).map { page ->
            page.map { purchase -> json.valueToTree<ObjectNode>(purchase).remove(hidden) }
        }
    }

    @ScopedProjection
    @GetMapping("/materials")
    @RequiresAction(Permission.PURCHASES_OPEN)
    fun materials(access: PlantAccess): List<StockMaterial> = purchasable.list(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/summary")
    @RequiresAction(Permission.PURCHASES_OPEN)
    fun summary(
        access: PlantAccess,
        @RequestParam materialId: UUID,
        @RequestParam(required = false) from: LocalDate?,
        @RequestParam(required = false) until: LocalDate?,
        @RequestParam(required = false) supplier: String?,
    ): PurchaseSummary {
        val (start, end) = PurchasePeriod.summary(from, until) { calendar.today(access.plant) }
        return purchases.summary(access.plant, materialId, start, end, Search.of(supplier), scope(access)) {
            pricesInUse.inUse(access.group, access.plant, materialId)
        }
    }

    @PutMapping("/{id}")
    @RequiresAction(Permission.PURCHASES_OPEN, Permission.PURCHASES_WRITE)
    fun record(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: PurchaseInput): Purchase {
        val order = PurchaseOrder.of(
            id,
            input.materialId,
            input.unitId,
            input.quantity.materialQuantity(),
            input.amount,
            BusinessDate.of(input.date, calendar.today(access.plant)),
            Text.clean(input.supplier),
        )
        return purchases.record(access.group, access.plant, order, access.actor)
    }

    @PutMapping("/{id}/reversal")
    @RequiresAction(Permission.PURCHASES_OPEN, Permission.PURCHASES_WRITE)
    fun reverse(access: PlantAccess, @PathVariable id: UUID): Purchase = purchases.reverse(access.group, access.plant, id, access.actor)

    /** Sem `@ScopedProjection`: altera o preço quem vê a fábrica inteira e todos os campos de Compras, o de preços inclusive. */
    @PutMapping("/prices/{materialId}")
    @RequiresAction(Permission.PURCHASES_OPEN, Permission.PURCHASES_WRITE)
    fun price(access: PlantAccess, @PathVariable materialId: UUID, @RequestBody input: MaterialPriceInput): PriceInUse {
        val text = input.unitPrice.decimalText(MaterialPrice.INVALID)
        return prices.setPrice(access.group, access.plant, materialId, input.unitId, text, access.actor)
    }

    private fun scope(access: PlantAccess) = authorizer.unitScope(access.actor, Permission.PURCHASES_OPEN, access.plant)
}
