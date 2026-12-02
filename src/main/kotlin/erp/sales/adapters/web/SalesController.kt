package erp.sales.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.costs.api.ActiveSalesChannel
import erp.costs.api.SalesChannelDirectory
import erp.sales.application.ProductBalance
import erp.sales.application.SalesService
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.shared.kernel.ensure
import erp.shared.web.integerAtLeast
import erp.stock.api.KitBalance
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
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
    val referencePrice: String? = null,
)

data class OpeningInput(val quantity: JsonNode)

data class DispatchInput(val date: LocalDate, val quantity: JsonNode)

data class CancellationInput(val date: LocalDate)

data class AdjustmentInput(val date: LocalDate, val quantity: JsonNode, val reason: String)

data class InspectionInput(val date: LocalDate, val good: JsonNode, val damaged: JsonNode, val reason: String)

private fun JsonNode.kits(minimum: Int) = integerAtLeast(minimum, "Quantidade de kits inválida")

@RestController
@RequestMapping("/api/units/{plant}/sales")
class SalesController(private val sales: SalesService, private val channels: SalesChannelDirectory, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Actions.SALES_READ)
    fun history(access: PlantAccess): List<Sale> =
        sales.history(access.plant.value, authorizer.unitScope(access.actor, Actions.SALES_READ, access.plant))

    @ScopedProjection
    @GetMapping("/channels")
    @RequiresAction(Actions.SALES_READ)
    fun channels(access: PlantAccess): List<ActiveSalesChannel> = channels.active(access.plant.value)

    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Actions.SALES_READ)
    fun products(access: PlantAccess): List<ProductBalance> = sales.products(access.group, access.plant.value)

    @PutMapping("/products/{product}/opening/{id}")
    @RequiresAction(Actions.SALES_READ, Actions.STOCK_WRITE)
    fun open(access: PlantAccess, @PathVariable product: UUID, @PathVariable id: UUID, @RequestBody input: OpeningInput): KitBalance =
        sales.open(access.group, access.plant.value, product, id, input.quantity.kits(0), access.actor)

    @PutMapping("/{id}")
    @RequiresAction(Actions.SALES_READ, Actions.SALES_WRITE)
    fun sell(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: SaleInput): Sale {
        val sale = Sale.confirm(
            id,
            input.productId,
            input.date,
            input.channel,
            input.quantity.kits(1),
            input.unitPrice,
            input.channelId,
            input.referencePrice,
        )
        return sales.sell(access.group, access.plant.value, sale, access.actor)
    }

    @ScopedProjection
    @GetMapping("/{id}/dispatches")
    @RequiresAction(Actions.SALES_READ)
    fun dispatches(access: PlantAccess, @PathVariable id: UUID): List<SaleDispatch> = sales.dispatches(access.plant.value, id)

    @PutMapping("/{id}/dispatches/{event}")
    @RequiresAction(Actions.SALES_READ, Actions.SALES_WRITE)
    fun dispatch(access: PlantAccess, @PathVariable id: UUID, @PathVariable event: UUID, @RequestBody input: DispatchInput): Sale =
        sales.dispatch(access.plant.value, id, event, input.date, input.quantity.kits(1), access.actor)

    @PutMapping("/{id}/cancellation")
    @RequiresAction(Actions.SALES_READ, Actions.SALES_WRITE)
    fun cancel(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: CancellationInput): Sale =
        sales.cancel(access.plant.value, id, input.date, access.actor)

    @PutMapping("/{id}/dispatches/{dispatch}/adjustments/{event}")
    @RequiresAction(Actions.SALES_READ, Actions.SALES_WRITE)
    fun adjust(
        access: PlantAccess,
        @PathVariable id: UUID,
        @PathVariable dispatch: UUID,
        @PathVariable event: UUID,
        @RequestBody input: AdjustmentInput,
    ): Sale {
        val record = ReturnRecord(ReturnKind.adjustment, input.date, input.quantity.kits(1), 0, input.reason.trim())
        return sales.recordReturn(access.plant.value, id, dispatch, event, record, access.actor)
    }

    /** A inspeção devolve kits ao estoque e por isso exige permissão de escrita no Estoque. */
    @PutMapping("/{id}/dispatches/{dispatch}/inspections/{event}")
    @RequiresAction(Actions.SALES_READ, Actions.STOCK_WRITE)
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
        val record = ReturnRecord(ReturnKind.inspection, input.date, quantity.toInt(), damaged, input.reason.trim())
        return sales.recordReturn(access.plant.value, id, dispatch, event, record, access.actor)
    }
}
