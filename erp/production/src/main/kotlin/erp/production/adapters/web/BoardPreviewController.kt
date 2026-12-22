package erp.production.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.BoardPreview
import erp.production.application.ProductionVisibility
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Prévia do Kanban de outra pessoa, para o administrador conferir a concessão. */
@RestController
@UnitRoutes(UnitModule.ADMINISTRATION)
class BoardPreviewController(private val visibility: ProductionVisibility) {
    @ScopedProjection
    @GetMapping("/api/units/{plant}/user-administration/people/{id}/preview")
    fun preview(@PathVariable plant: String, @PathVariable id: UUID): BoardPreview = visibility.preview(currentActor(), PlantId(plant), id)
}
