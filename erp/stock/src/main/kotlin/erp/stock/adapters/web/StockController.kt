package erp.stock.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.api.ItemPhoto
import erp.shared.kernel.Quantity
import erp.shared.web.materialQuantity
import erp.stock.application.InventoryMaterial
import erp.stock.application.InventoryProduct
import erp.stock.application.ListedProduct
import erp.stock.application.MaterialLedgerService
import erp.stock.application.ProductStockQuery
import erp.stock.application.StockCounting
import erp.stock.application.StockInventoryService
import erp.stock.domain.Balance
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

@RestController
@RequestMapping("/api/units/{plant}/stock/materials")
@UnitRoutes(UnitModule.STOCK)
class StockController(
    private val stock: MaterialLedgerService,
    private val inventory: StockInventoryService,
    private val counting: StockCounting,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.STOCK_OPEN)
    fun materials(access: PlantAccess): List<InventoryMaterial> = inventory.materials(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/{materialId}")
    @RequiresAction(Permission.STOCK_OPEN)
    fun balance(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @RequestParam(required = false) after: String?,
        @RequestParam(required = false) releasesAfter: String?,
    ): Balance {
        val scope = authorizer.unitScope(access.actor, Permission.STOCK_OPEN, access.plant)
        return inventory.balance(scope, access.plant, materialId, after, releasesAfter)
    }

    /** Só administrador lança o inventário inicial (ADR 0054). */
    @PutMapping("/{materialId}/opening/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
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
        stock.receive(access.group, access.plant, materialId, requestId, access.actor, Quantity.of(input.amount()), input.unitId)
        return shown(access, materialId)
    }

    /** O estorno do inventário inicial é do administrador; o da entrada, de quem lança (ADR 0054). */
    @PutMapping("/{materialId}/reversals/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)
    fun reverse(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: ReverseStock,
    ): Balance {
        counting.authorizeReversal(access, materialId, input.sourceId)
        inventory.requireStockEntry(access.plant, input.sourceId)
        stock.reverseEntry(access.group, access.plant, materialId, requestId, access.actor, input.sourceId)
        return shown(access, materialId)
    }

    /** O extrato devolvido após o lançamento passa pelo mesmo recorte de campos da leitura. */
    private fun shown(access: PlantAccess, material: UUID) =
        inventory.balance(authorizer.unitScope(access.actor, Permission.STOCK_OPEN, access.plant), access.plant, material)
}

@RestController
@RequestMapping("/api/units/{plant}/stock")
@UnitRoutes(UnitModule.STOCK)
class ProductStockController(
    private val stock: ProductStockQuery,
    private val inventory: StockInventoryService,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.STOCK_OPEN)
    fun products(access: PlantAccess): List<ListedProduct> = stock.products(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/products/{productId}")
    @RequiresAction(Permission.STOCK_OPEN)
    fun balance(access: PlantAccess, @PathVariable productId: UUID, @RequestParam(required = false) after: String?): InventoryProduct =
        stock.balance(authorizer.unitScope(access.actor, Permission.STOCK_OPEN, access.plant), access.plant, productId, after)

    /** Foto de material ou produto para quem lê o estoque, mesmo sem acesso à Engenharia. */
    @ScopedProjection
    @GetMapping("/items/{id}/photo")
    @RequiresAction(Permission.STOCK_OPEN)
    fun photo(access: PlantAccess, @PathVariable id: UUID): ItemPhoto = inventory.photo(access.group, id)
}
