package erp.productivity.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.productivity.application.MachineBoard
import erp.productivity.application.MachineService
import erp.productivity.domain.Preventive
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** A [revision] é a que a tela mostrava, na edição; o cadastro novo vai sem ela (ADR 0043). */
data class MachineInput(val name: String, val sectorId: String, val revision: Int? = null)

@RestController
@RequestMapping("/api/units/{plant}/productivity/machines")
@UnitRoutes(UnitModule.PRODUCTIVITY)
class MachineController(private val machines: MachineService) {
    @ScopedProjection
    @GetMapping
    fun board(@PathVariable plant: String): MachineBoard = machines.board(currentActor(), PlantId(plant))

    @ScopedProjection
    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun save(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: MachineInput) =
        machines.save(currentActor(), PlantId(plant), id, input.name, input.sectorId, input.revision)

    @ScopedProjection
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@PathVariable plant: String, @PathVariable id: UUID) = machines.remove(currentActor(), PlantId(plant), id)

    @ScopedProjection
    @PutMapping("/{id}/preventives/{preventive}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun savePreventive(
        @PathVariable plant: String,
        @PathVariable id: UUID,
        @PathVariable preventive: UUID,
        @RequestBody input: Preventive.Request,
    ) = machines.savePreventive(currentActor(), PlantId(plant), id, preventive, input)

    @ScopedProjection
    @DeleteMapping("/{id}/preventives/{preventive}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removePreventive(@PathVariable plant: String, @PathVariable id: UUID, @PathVariable preventive: UUID) =
        machines.removePreventive(currentActor(), PlantId(plant), id, preventive)
}
