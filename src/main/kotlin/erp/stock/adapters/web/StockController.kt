package erp.stock.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.api.ItemPhoto
import erp.engineering.api.StockItemReference
import erp.shared.kernel.PlantId
import erp.shared.kernel.forbidden
import erp.shared.web.currentActor
import erp.shared.web.decimalText
import erp.shared.web.materialQuantity
import erp.stock.api.Balance
import erp.stock.application.InventoryMaterial
import erp.stock.application.InventoryProduct
import erp.stock.application.MaterialLedgerService
import erp.stock.application.StockInventoryService
import erp.stock.domain.OpeningCost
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

/** Quantidade em texto decimal, como no contrato; números JSON são recusados para não perder precisão. */
data class IncomingStock(val quantity: JsonNode, val unitId: UUID) {
    fun amount(): BigDecimal = quantity.materialQuantity()
}

data class ReverseStock(val sourceId: UUID)

/** Custo em texto decimal (`35.90`); número JSON é recusado, como nas quantidades. */
data class OpeningCostInput(val unitCost: JsonNode)

@RestController
@RequestMapping("/api/units/{plant}/stock/materials")
@UnitRoutes(UnitModule.STOCK)
class StockController(
    private val stock: MaterialLedgerService,
    private val inventory: StockInventoryService,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.STOCK_OPEN)
    fun materials(access: PlantAccess): List<InventoryMaterial> = inventory.materials(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/{materialId}")
    fun balance(@PathVariable plant: String, @PathVariable materialId: UUID, @RequestParam(required = false) after: String?): Balance =
        inventory.balance(
            authorizer.unitScope(currentActor(), Permission.STOCK_OPEN, PlantId(plant)),
            PlantId(plant),
            materialId,
            after,
        )

    @PutMapping("/{materialId}/opening/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)
    fun open(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: IncomingStock,
    ): Balance {
        stock.open(access.group, access.plant, materialId, requestId, access.actor, input.amount(), input.unitId)
        return shown(access, materialId)
    }

    @PutMapping("/{materialId}/receipts/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)
    fun receipt(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: IncomingStock,
    ): Balance {
        stock.receive(access.group, access.plant, materialId, requestId, access.actor, input.amount(), input.unitId)
        return shown(access, materialId)
    }

    @PutMapping("/{materialId}/reversals/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)
    fun reverse(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: ReverseStock,
    ): Balance {
        stock.reverse(access.group, access.plant, materialId, requestId, access.actor, input.sourceId)
        return shown(access, materialId)
    }

    /** Só o administrador informa o custo unitário do inventário inicial, usado em Custos enquanto o material não tem compra. */
    @ScopedProjection
    @PutMapping("/{materialId}/opening-cost")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    fun openingCost(access: PlantAccess, @PathVariable materialId: UUID, @RequestBody input: OpeningCostInput): Balance {
        val scope = authorizer.unitScope(access.actor, Permission.STOCK_OPEN, access.plant)
        if (!scope.shows(Permission.STOCK_COSTS)) forbidden()
        stock.setOpeningCost(access.group, access.plant, materialId, input.unitCost.decimalText(OpeningCost.INVALID), access.actor)
        return inventory.balance(scope, access.plant, materialId)
    }

    /** O extrato devolvido após o lançamento passa pelo mesmo recorte de campos da leitura. */
    private fun shown(access: PlantAccess, material: UUID) =
        inventory.balance(authorizer.unitScope(access.actor, Permission.STOCK_OPEN, access.plant), access.plant, material)
}

@RestController
@RequestMapping("/api/units/{plant}/stock")
@UnitRoutes(UnitModule.STOCK)
class ProductStockController(private val inventory: StockInventoryService) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.STOCK_OPEN)
    fun products(access: PlantAccess): List<StockItemReference> = inventory.products(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/products/{productId}")
    @RequiresAction(Permission.STOCK_OPEN)
    fun balance(access: PlantAccess, @PathVariable productId: UUID): InventoryProduct =
        inventory.productBalance(access.group, access.plant, productId)

    /** Foto de material ou produto para quem lê o estoque, mesmo sem acesso à Engenharia. */
    @ScopedProjection
    @GetMapping("/items/{id}/photo")
    @RequiresAction(Permission.STOCK_OPEN)
    fun photo(access: PlantAccess, @PathVariable id: UUID): ItemPhoto = inventory.photo(access.group, id)
}
