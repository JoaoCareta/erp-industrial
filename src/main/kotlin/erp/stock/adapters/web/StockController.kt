package erp.stock.adapters.web

import erp.access.api.Actions
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.shared.web.materialQuantity
import erp.stock.api.Balance
import erp.stock.api.StockMaterial
import erp.stock.application.MaterialLedgerService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.util.UUID

/** Quantidade em texto decimal, como no contrato; números JSON são recusados para não perder precisão. */
data class IncomingStock(val quantity: JsonNode, val unitId: UUID) {
    fun amount(): BigDecimal = quantity.materialQuantity()
}

data class ReverseStock(val sourceId: UUID)

@RestController
@RequestMapping("/api/units/{plant}/stock/materials")
class StockController(private val stock: MaterialLedgerService) {
    @GetMapping
    @RequiresAction(Actions.STOCK_READ)
    fun materials(access: PlantAccess): List<StockMaterial> = stock.list(access.group, access.plant.value)

    @GetMapping("/{materialId}")
    @RequiresAction(Actions.STOCK_READ)
    fun balance(access: PlantAccess, @PathVariable materialId: UUID): Balance = stock.balance(access.group, access.plant.value, materialId)

    @PutMapping("/{materialId}/opening/{requestId}")
    @RequiresAction(Actions.STOCK_READ, Actions.STOCK_WRITE)
    fun open(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: IncomingStock,
    ): Balance = stock.open(access.group, access.plant.value, materialId, requestId, access.actor, input.amount(), input.unitId)

    @PutMapping("/{materialId}/receipts/{requestId}")
    @RequiresAction(Actions.STOCK_READ, Actions.STOCK_WRITE)
    fun receipt(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: IncomingStock,
    ): Balance = stock.receive(access.group, access.plant.value, materialId, requestId, access.actor, input.amount(), input.unitId)

    @PutMapping("/{materialId}/reversals/{requestId}")
    @RequiresAction(Actions.STOCK_READ, Actions.STOCK_WRITE)
    fun reverse(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: ReverseStock,
    ): Balance = stock.reverse(access.group, access.plant.value, materialId, requestId, access.actor, input.sourceId)
}
