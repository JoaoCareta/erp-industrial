package erp.stock.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.engineering.api.ItemPhoto
import erp.engineering.api.StockItemReference
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import erp.shared.web.materialQuantity
import erp.stock.api.Balance
import erp.stock.application.InventoryMaterial
import erp.stock.application.InventoryProduct
import erp.stock.application.MaterialLedgerService
import erp.stock.application.StockInventoryService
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
class StockController(
    private val stock: MaterialLedgerService,
    private val inventory: StockInventoryService,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Actions.STOCK_READ)
    fun materials(access: PlantAccess): List<InventoryMaterial> = inventory.materials(access.group, access.plant.value)

    @ScopedProjection
    @GetMapping("/{materialId}")
    fun balance(@PathVariable plant: String, @PathVariable materialId: UUID): Balance =
        inventory.balance(authorizer.unitScope(currentActor(), Actions.STOCK_READ, PlantId(plant)), plant, materialId)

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

@RestController
@RequestMapping("/api/units/{plant}/stock")
class ProductStockController(private val inventory: StockInventoryService) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Actions.STOCK_READ)
    fun products(access: PlantAccess): List<StockItemReference> = inventory.products(access.group, access.plant.value)

    @ScopedProjection
    @GetMapping("/products/{productId}")
    @RequiresAction(Actions.STOCK_READ)
    fun balance(access: PlantAccess, @PathVariable productId: UUID): InventoryProduct =
        inventory.productBalance(access.group, access.plant.value, productId)

    /** Foto de material ou produto para quem lê o estoque, mesmo sem acesso à Engenharia. */
    @ScopedProjection
    @GetMapping("/items/{id}/photo")
    @RequiresAction(Actions.STOCK_READ)
    fun photo(access: PlantAccess, @PathVariable id: UUID): ItemPhoto = inventory.photo(access.group, id)
}
