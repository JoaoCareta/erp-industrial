package erp.stock.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.shared.kernel.Caps
import erp.shared.kernel.Quantity
import erp.shared.kernel.ensure
import erp.shared.web.decimalText
import erp.shared.web.integerAtLeast
import erp.shared.web.typedDecimal
import erp.stock.application.FinishedAdjustmentService
import erp.stock.application.MaterialLedgerService
import erp.stock.application.PartStockService
import erp.stock.domain.FinishedAdjustment
import erp.stock.domain.PartAdjustment
import erp.stock.domain.Posting
import erp.stock.domain.StockTarget
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

private const val UNITS = "Informe um número inteiro de unidades"

/** O físico do razão, com sinal e até seis casas, como o servidor o mostrou. */
private val SHOWN_BALANCE = Regex("""-?\d{1,12}(\.\d{1,6})?""")

private fun JsonNode.shownBalance(): Quantity {
    val text = decimalText("Informe o estoque atual como texto decimal")
    ensure(SHOWN_BALANCE.matches(text)) { "Informe o estoque atual como a tela o mostra" }
    return Quantity.of(text.toBigDecimal())
}

/** [current] é o físico que a tela mostrava, em texto decimal; [target], o contado, zero ou mais, com até duas casas. */
data class MaterialAdjustmentInput(val current: JsonNode, val target: JsonNode, val unitId: UUID) {
    fun posting(request: UUID): Posting.Adjustment {
        val counted = Quantity.of(target.typedDecimal("Informe uma quantidade a partir de zero, com até duas casas decimais"))
        return Posting.Adjustment(request, StockTarget(current.shownBalance(), counted), unitId)
    }
}

/** O físico [current], que a tela mostrava e pode ser negativo, e o contado [target], zero ou mais, em unidades inteiras. */
private fun counted(current: JsonNode, target: JsonNode) =
    StockTarget(current.integerAtLeast(-Caps.UNITS, UNITS).toLong(), target.integerAtLeast(0, UNITS).toLong())

/** [stage] é a etapa do roteiro; nula é a peça pronta. */
data class PartAdjustmentInput(val current: JsonNode, val target: JsonNode, val stage: String? = null) {
    fun to() = counted(current, target)
}

data class ProductAdjustmentInput(val current: JsonNode, val target: JsonNode) {
    fun to() = counted(current, target)
}

/**
 * O ajuste do estoque pelo administrador, a qualquer momento, nos quatro saldos (ADR 0055). Nenhuma rota devolve o saldo: a tela o
 * relê.
 */
@RestController
@RequestMapping("/api/units/{plant}/stock")
@UnitRoutes(UnitModule.STOCK)
class StockAdjustmentController(
    private val materials: MaterialLedgerService,
    private val parts: PartStockService,
    private val products: FinishedAdjustmentService,
) {
    @PutMapping("/materials/{materialId}/adjustments/{requestId}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun material(
        access: PlantAccess,
        @PathVariable materialId: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: MaterialAdjustmentInput,
    ) = materials.adjust(access.group, access.plant, materialId, input.posting(requestId), access.actor)

    @PutMapping("/parts/{partId}/adjustments/{key}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun part(access: PlantAccess, @PathVariable partId: UUID, @PathVariable key: UUID, @RequestBody input: PartAdjustmentInput) =
        parts.adjust(access.group, access.plant, PartAdjustment(key, partId, input.stage, input.to()), access.actor)

    @PutMapping("/products/{productId}/adjustments/{key}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun product(
        access: PlantAccess,
        @PathVariable productId: UUID,
        @PathVariable key: UUID,
        @RequestBody input: ProductAdjustmentInput,
    ) = products.adjust(access.group, access.plant, FinishedAdjustment(key, productId, input.to()), access.actor)
}
