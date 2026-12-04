package erp.sales.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.costs.api.ActiveSalesChannel
import erp.costs.api.SalesChannelDirectory
import erp.sales.application.ProductBalance
import erp.sales.application.SalesService
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Caps
import erp.shared.kernel.Page
import erp.shared.kernel.Reason
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.web.integerAtLeast
import erp.stock.api.KitBalance
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

data class SaleInput(
    val productId: UUID,
    val date: LocalDate,
    val channel: String,
    val quantity: JsonNode,
    val unitPrice: String,
    val channelId: String? = null,
)

/** Taxas do canal para o produto: percentuais em pontos-base e taxa fixa em centavos; nulo é taxa não configurada. */
data class SaleChannelRates(val commission: Long?, val fixed: Long?, val payment: Long?, val tax: Long?)

/** Canal habilitado com o preço sugerido (referência do canal ou preço base) e as taxas, nulos quando ocultos. */
data class SaleChannelTerms(val id: String, val name: String, val price: String?, val rates: SaleChannelRates?)

data class ProductChannelTerms(val productId: UUID, val channels: List<SaleChannelTerms>)

data class OpeningInput(val quantity: JsonNode)

data class OpeningCorrectionInput(val quantity: JsonNode, val reason: String)

data class DispatchInput(val date: LocalDate, val quantity: JsonNode)

data class CancellationInput(val date: LocalDate)

data class AdjustmentInput(val date: LocalDate, val quantity: JsonNode, val reason: String)

data class InspectionInput(val date: LocalDate, val good: JsonNode, val damaged: JsonNode, val reason: String)

private fun JsonNode.kits(minimum: Int) = integerAtLeast(minimum, "Informe de $minimum a ${Caps.KITS} kits", Caps.KITS)

@RestController
@RequestMapping("/api/units/{plant}/sales")
@UnitRoutes(UnitModule.SALES)
class SalesController(
    private val sales: SalesService,
    private val channels: SalesChannelDirectory,
    private val authorizer: Authorizer,
    private val calendar: PlantDirectory,
) {
    private fun PlantAccess.day(date: LocalDate) = BusinessDate.of(date, calendar.today(plant))

    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.SALES_OPEN)
    fun history(
        access: PlantAccess,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) after: String?,
    ): Page<Sale> =
        sales.history(access.group, access.plant, authorizer.unitScope(access.actor, Permission.SALES_OPEN, access.plant), q, after)

    @ScopedProjection
    @GetMapping("/{id}")
    @RequiresAction(Permission.SALES_OPEN)
    fun sale(access: PlantAccess, @PathVariable id: UUID): Sale =
        sales.sale(access.plant, authorizer.unitScope(access.actor, Permission.SALES_OPEN, access.plant), id)

    @ScopedProjection
    @GetMapping("/channels")
    @RequiresAction(Permission.SALES_OPEN)
    fun channels(access: PlantAccess): List<ActiveSalesChannel> = channels.active(access.plant)

    /** Preço sugerido e taxas de cada produto por canal habilitado; sem preços de Vendas não há preço, sem margem não há taxas. */
    @ScopedProjection
    @GetMapping("/channel-terms")
    @RequiresAction(Permission.SALES_OPEN)
    fun terms(access: PlantAccess): List<ProductChannelTerms> {
        val scope = authorizer.unitScope(access.actor, Permission.SALES_OPEN, access.plant)
        val prices = scope.legacy || scope.allowsField(Permission.SALES_PRICES)
        val margin = scope.legacy || scope.allowsField(Permission.SALES_MARGIN)
        return sales.terms(access.group, access.plant).map { (product, channels) ->
            ProductChannelTerms(
                product,
                channels.map {
                    SaleChannelTerms(
                        it.id,
                        it.name,
                        it.price?.toPlainString()?.takeIf { prices },
                        SaleChannelRates(it.commission, it.fixed, it.payment, it.tax).takeIf { margin },
                    )
                },
            )
        }
    }

    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.SALES_OPEN)
    fun products(access: PlantAccess): List<ProductBalance> = sales.products(access.group, access.plant)

    @PutMapping("/products/{product}/opening/{id}")
    @RequiresAction(Permission.SALES_OPEN, Permission.STOCK_WRITE)
    fun open(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody input: OpeningInput): KitBalance =
        sales.open(access.group, access.plant, product, id, input.quantity.kits(0), access.actor)

    /** Só administrador corrige o inventário inicial (auditoria N6). */
    @PutMapping("/products/{product}/opening/correction")
    @RequiresAction(Permission.SALES_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    fun correctOpening(access: PlantAccess, @PathVariable product: UUID, @RequestBody input: OpeningCorrectionInput): KitBalance =
        sales.correctOpening(access.group, access.plant, product, input.quantity.kits(0), Reason.of(input.reason), access.actor)

    @PutMapping("/{id}")
    @RequiresAction(Permission.SALES_OPEN, Permission.SALES_WRITE)
    fun sell(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: SaleInput): Sale {
        val sale = Sale.confirm(
            id,
            input.productId,
            access.day(input.date),
            input.channel,
            input.quantity.kits(1),
            input.unitPrice,
            input.channelId,
        )
        return sales.sell(access.group, access.plant, sale, access.actor)
    }

    @ScopedProjection
    @GetMapping("/{id}/dispatches")
    @RequiresAction(Permission.SALES_OPEN)
    fun dispatches(access: PlantAccess, @PathVariable id: UUID): List<SaleDispatch> = sales.dispatches(access.plant, id)

    @PutMapping("/{id}/dispatches/{event}")
    @RequiresAction(Permission.SALES_OPEN, Permission.SALES_WRITE)
    fun dispatch(access: PlantAccess, @PathVariable id: UUID, @PathVariable event: UUID, @RequestBody input: DispatchInput): Sale =
        sales.dispatch(access.plant, id, event, access.day(input.date), input.quantity.kits(1), access.actor)

    @PutMapping("/{id}/cancellation")
    @RequiresAction(Permission.SALES_OPEN, Permission.SALES_WRITE)
    fun cancel(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: CancellationInput): Sale =
        sales.cancel(access.plant, id, access.day(input.date), access.actor)

    @PutMapping("/{id}/dispatches/{dispatch}/adjustments/{event}")
    @RequiresAction(Permission.SALES_OPEN, Permission.SALES_WRITE)
    fun adjust(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable dispatch: UUID,
        @PathVariable event: UUID,
        @RequestBody input: AdjustmentInput,
    ): Sale {
        val record = ReturnRecord(ReturnKind.ADJUSTMENT, access.day(input.date), input.quantity.kits(1), 0, Text.clean(input.reason))
        return sales.recordReturn(access.plant, id, dispatch, event, record, access.actor)
    }

    /** A inspeção devolve kits ao estoque e por isso exige permissão de escrita no Estoque. */
    @PutMapping("/{id}/dispatches/{dispatch}/inspections/{event}")
    @RequiresAction(Permission.SALES_OPEN, Permission.STOCK_WRITE)
    fun inspect(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable dispatch: UUID,
        @PathVariable event: UUID,
        @RequestBody input: InspectionInput,
    ): Sale {
        val good = input.good.kits(0)
        val damaged = input.damaged.kits(0)
        val quantity = good.toLong() + damaged
        ensure(quantity in 1..Int.MAX_VALUE.toLong()) { "Quantidade devolvida inválida" }
        val record = ReturnRecord(ReturnKind.INSPECTION, access.day(input.date), quantity.toInt(), damaged, Text.clean(input.reason))
        return sales.recordReturn(access.plant, id, dispatch, event, record, access.actor)
    }
}
