package erp.production.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.ReleasePreview
import erp.production.domain.MaterialAvailability
import erp.production.domain.OpenOrder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** O aviso de falta (composição, 5.4): necessário, disponível e falta de cada material, na OS ou antes de criá-la. */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class OrderMaterialsController(private val orders: ReleasePreview) {
    @ScopedProjection
    @GetMapping("/materials")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun preview(
        access: PlantAccess,
        @RequestParam productId: UUID,
        @RequestParam version: Int,
        @RequestParam quantity: Int,
    ): List<MaterialAvailability> = orders.availability(access.group, access.plant, productId, version, quantity)

    @ScopedProjection
    @GetMapping("/open")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun open(access: PlantAccess, @RequestParam productId: UUID): List<OpenOrder> = orders.open(access.plant, productId)

    @ScopedProjection
    @GetMapping("/{id}/materials")
    @RequiresAction(Permission.ORDERS_OPEN)
    fun availability(access: PlantAccess, @PathVariable id: UUID): List<MaterialAvailability> =
        orders.availability(access.group, access.plant, id)
}
