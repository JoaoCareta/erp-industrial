package erp.stock.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.shared.kernel.Reason
import erp.shared.web.integerAtLeast
import erp.shared.web.optionalDecimalText
import erp.stock.application.NumberedPartStock
import erp.stock.application.PartStockService
import erp.stock.application.StockCounting
import erp.stock.domain.PartCost
import erp.stock.domain.PartDetail
import erp.stock.domain.PartMove
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartStockRow
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * Lançamento manual de peça: [kind] é a chave de um [PartMoveKind] manual; a quantidade, um inteiro JSON; [origin], só no
 * estorno; [stage], a etapa (nula é a pronta); [unitCost], texto em reais, só no inventário inicial; [orderId], a OS que
 * guardava a peça pronta perdida (nula é das livres).
 */
data class PartMoveInput(
    val kind: String,
    val quantity: JsonNode,
    val reason: String,
    val origin: UUID? = null,
    val stage: String? = null,
    val unitCost: JsonNode? = null,
    val orderId: UUID? = null,
)

@RestController
@RequestMapping("/api/units/{plant}/stock/parts")
@UnitRoutes(UnitModule.STOCK)
class PartStockController(
    private val parts: PartStockService,
    private val numbered: NumberedPartStock,
    private val counting: StockCounting,
    private val authorizer: Authorizer,
) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.STOCK_OPEN)
    fun list(access: PlantAccess): List<PartStockRow> = parts.list(access.group, access.plant, costs(access))

    @ScopedProjection
    @GetMapping("/{partId}")
    @RequiresAction(Permission.STOCK_OPEN)
    fun detail(access: PlantAccess, @PathVariable partId: UUID, @RequestParam(required = false) after: String?): PartDetail =
        numbered.detail(access.group, access.plant, partId, after, costs(access)).people(people(access))

    /** Lança quem tem `stock.write` (ADR 0017); inventário inicial, o estorno dele e o do antigo ajuste para mais, só o administrador (ADR 0054). */
    @ScopedProjection
    @PutMapping("/{partId}/movements/{key}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE)
    fun move(access: PlantAccess, @PathVariable partId: UUID, @PathVariable key: UUID, @RequestBody input: PartMoveInput): PartDetail {
        val quantity = input.quantity.integerAtLeast(1)
        val kind = PartMoveKind.parse(input.kind)
        val costs = costs(access)
        val unitCost = PartCost.typed(kind, input.unitCost.optionalDecimalText(PartCost.INVALID_COST), costs)
        val reason = Reason.of(input.reason).text
        val move = PartMove(key, partId, kind, quantity, reason, input.origin, input.stage, unitCost, input.orderId)
        counting.authorize(access, move)
        return numbered.move(access.group, access.plant, partId, move, access.actor, costs).people(people(access))
    }

    /** O custo aparece, e é aceito no inventário inicial, só para quem vê os custos do estoque. */
    private fun costs(access: PlantAccess) =
        authorizer.scope(access.actor, Permission.STOCK_OPEN, access.plant).shows(Permission.STOCK_COSTS)

    /** Quem lançou cada movimento do histórico aparece só para quem vê as pessoas do estoque. */
    private fun people(access: PlantAccess) =
        authorizer.scope(access.actor, Permission.STOCK_OPEN, access.plant).shows(Permission.STOCK_PEOPLE)
}
