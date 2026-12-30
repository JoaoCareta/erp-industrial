package erp.production.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.StageStartVisibility
import erp.production.application.WorkedCorrections
import erp.production.domain.Execution
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import erp.shared.web.integerAtLeast
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID

/** A etapa que a pessoa inicia: a peça e a etapa pelos índices da OS inteira, como no apontamento. */
data class StageStartInput(val pieceIndex: JsonNode, val stepIndex: JsonNode)

/** O apontamento e os minutos que o administrador corrige; o limite de 1 a 99 h 59 é do domínio. */
data class WorkedCorrectionInput(val reportId: UUID, val minutes: JsonNode)

/**
 * Início e fim da tarefa no Kanban: iniciar a etapa e cancelar o próprio início, recortados como o apontamento, e a correção do
 * tempo do apontamento pelo administrador.
 */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class StageTimeController(private val visibility: StageStartVisibility, private val corrections: WorkedCorrections) {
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

    /** Só quem administra os acessos da fábrica corrige; o id da chave é o da correção. */
    @PutMapping("/{id}/worked-corrections/{requestId}")
    @RequiresAction(Permission.ADMIN_OPEN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun correct(access: PlantAccess, @PathVariable id: UUID, @PathVariable requestId: UUID, @RequestBody input: WorkedCorrectionInput) {
        val minutes = input.minutes.integerAtLeast(0, "Informe um tempo de 1 min a 99 h 59", Int.MAX_VALUE)
        corrections.correct(access, id, requestId, input.reportId, minutes)
    }
}
