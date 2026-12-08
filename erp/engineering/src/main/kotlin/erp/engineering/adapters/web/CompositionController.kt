package erp.engineering.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.application.RepublicationService
import erp.engineering.domain.FrozenPart
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** A composição pelas fichas das peças: os produtos desatualizados e a nova versão de cada um (composição, 4.5). */
@RestController
@RequestMapping("/api/units/{plant}")
@UnitRoutes(UnitModule.ENGINEERING)
class CompositionController(private val republication: RepublicationService) {
    @ScopedProjection
    @GetMapping("/parts/{part}/outdated-products")
    @RequiresAction(Permission.ENGINEERING_OPEN)
    fun outdated(access: PlantAccess, @PathVariable part: UUID): List<FrozenPart> = republication.outdated(access.group, part)

    @ScopedProjection
    @PostMapping("/products/{product}/versions/{version}/republication")
    @RequiresAction(Permission.ENGINEERING_PUBLISH, group = true)
    fun republish(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): Int =
        republication.republish(access.group, product, version, access.actor, access.actorName)
}
