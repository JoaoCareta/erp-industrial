package erp.production.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.api.PlannedMaterial
import erp.production.application.ProductionVisibility
import erp.production.domain.StageCommand
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** O previsto exato que o formulário de apontamento do Kanban mostra (Economia), pela conta da baixa automática. */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class PlannedMaterialsController(private val visibility: ProductionVisibility) {
    /** O previsto de [quantity] concluídas e [lost] perdidas na etapa [stepIndex] da peça [pieceIndex]. */
    @ScopedProjection
    @GetMapping("/{id}/planned-materials")
    fun planned(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @RequestParam pieceIndex: Int,
        @RequestParam stepIndex: Int,
        @RequestParam quantity: Int,
        @RequestParam(defaultValue = "0") lost: Int,
    ): List<PlannedMaterial> =
        visibility.planned(currentActor(), PlantId(plant), id, StageCommand(pieceIndex, stepIndex, quantity, lost = lost))
}
