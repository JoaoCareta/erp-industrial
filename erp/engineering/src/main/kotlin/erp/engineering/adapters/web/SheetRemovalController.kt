package erp.engineering.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.application.SheetRemovalService
import erp.engineering.domain.Kind
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Excluir uma versão da ficha, só para o administrador do grupo, como excluir o cadastro (ADR 0020). */
@RestController
@RequestMapping("/api/units/{plant}")
@UnitRoutes(UnitModule.ENGINEERING)
class SheetRemovalController(private val removal: SheetRemovalService) {
    @DeleteMapping("/products/{product}/versions/{version}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, Permission.ADMIN_OPEN, group = true)
    fun product(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int) =
        removal.remove(access.group, access.plant, Kind.PRODUCT, product, version, access.actor)

    @DeleteMapping("/intermediate-products/{intermediateProduct}/versions/{version}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, Permission.ADMIN_OPEN, group = true)
    fun intermediateProduct(access: PlantAccess, @PathVariable intermediateProduct: UUID, @PathVariable version: Int) =
        removal.remove(access.group, access.plant, Kind.MATERIAL, intermediateProduct, version, access.actor)

    @DeleteMapping("/parts/{part}/versions/{version}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(Permission.ENGINEERING_EDIT, Permission.ADMIN_OPEN, group = true)
    fun part(access: PlantAccess, @PathVariable part: UUID, @PathVariable version: Int) =
        removal.remove(access.group, access.plant, Kind.PART, part, version, access.actor)
}
