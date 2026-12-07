package erp.stock.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.shared.kernel.Reason
import erp.shared.web.integerAtLeast
import erp.stock.application.PartStockService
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

/** Lançamento manual de peça: [kind] é a chave do [PartMoveKind]; a quantidade, um inteiro JSON; [origin], só no estorno. */
data class PartMoveInput(val kind: String, val quantity: JsonNode, val reason: String, val origin: UUID? = null)

@RestController
@RequestMapping("/api/units/{plant}/stock/parts")
@UnitRoutes(UnitModule.STOCK)
class PartStockController(private val parts: PartStockService) {
    @ScopedProjection
    @GetMapping
    @RequiresAction(Permission.STOCK_OPEN)
    fun list(access: PlantAccess): List<PartStockRow> = parts.list(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/{partId}")
    @RequiresAction(Permission.STOCK_OPEN)
    fun detail(access: PlantAccess, @PathVariable partId: UUID, @RequestParam(required = false) after: String?): PartDetail =
        parts.detail(access.group, access.plant, partId, after)

    /** Só o administrador lança, como no custo do inventário inicial. */
    @ScopedProjection
    @PutMapping("/{partId}/movements/{key}")
    @RequiresAction(Permission.STOCK_OPEN, Permission.STOCK_WRITE, Permission.ADMIN_OPEN)
    fun move(access: PlantAccess, @PathVariable partId: UUID, @PathVariable key: UUID, @RequestBody input: PartMoveInput): PartDetail {
        val quantity = input.quantity.integerAtLeast(1)
        val move = PartMove(key, partId, PartMoveKind.parse(input.kind), quantity, Reason.of(input.reason).text, input.origin)
        return parts.move(access.group, access.plant, partId, move, access.actor)
    }
}
