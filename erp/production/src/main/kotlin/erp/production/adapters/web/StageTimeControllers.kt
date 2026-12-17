package erp.production.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.api.Execution
import erp.production.application.StageStartVisibility
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/** A etapa que a pessoa inicia: a peça e a etapa pelos índices da OS inteira, como no apontamento. */
data class StageStartInput(val pieceIndex: JsonNode, val stepIndex: JsonNode)

/** Início e fim da tarefa no Kanban: iniciar a etapa e cancelar o próprio início, recortados como o apontamento. */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class StageTimeController(private val visibility: StageStartVisibility) {
    @ScopedProjection
    @PutMapping("/{id}/stage-starts/{requestId}")
    fun start(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @PathVariable requestId: UUID,
        @RequestBody input: StageStartInput,
    ): Execution = visibility.start(
        currentActor(),
        PlantId(plant),
        id,
        requestId,
        input.pieceIndex.integerAtLeast(0),
        input.stepIndex.integerAtLeast(0),
    )

    /** O id do início é a chave do `PUT` que o criou. */
    @ScopedProjection
    @DeleteMapping("/{id}/stage-starts/{requestId}")
    fun cancel(@PathVariable plant: String, @PathVariable id: UUID, @PathVariable requestId: UUID): Execution =
        visibility.cancel(currentActor(), PlantId(plant), id, requestId)
}
