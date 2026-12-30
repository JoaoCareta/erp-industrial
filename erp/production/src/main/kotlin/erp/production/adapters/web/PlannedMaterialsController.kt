package erp.production.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.ProductionVisibility
import erp.production.domain.PlannedMaterial
import erp.production.domain.StageCommand
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** O previsto exato que o formulário de apontamento do Kanban mostra (Economia), pela conta da baixa automática. */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class PlannedMaterialsController(private val visibility: ProductionVisibility) {
    /** O previsto do apontamento da [query] na OS [id]. */
    @ScopedProjection
    @GetMapping("/{id}/planned-materials")
    fun planned(@PathVariable plant: String, @PathVariable id: UUID, query: PlannedQuery): List<PlannedMaterial> =
        visibility.planned(currentActor(), PlantId(plant), id, query.command())
}

/**
 * A consulta do previsto, lida dos parâmetros: [quantity] concluídas e [lost] perdidas do lote e [excess] e [excessLost] do
 * excedente, na etapa [stepIndex] da peça [pieceIndex]; os quatro últimos valem zero sem valor.
 */
data class PlannedQuery(
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val lost: Int = 0,
    val excess: Int = 0,
    val excessLost: Int = 0,
) {
    fun command() = StageCommand(pieceIndex, stepIndex, quantity, lost = lost, excess = excess, excessLost = excessLost)
}
