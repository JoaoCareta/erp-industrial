package erp.productivity.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.productivity.application.MaintenanceService
import erp.productivity.application.WorkRange
import erp.productivity.domain.Maintenance
import erp.productivity.domain.MaintenanceEntry
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/units/{plant}/productivity/maintenance")
@UnitRoutes(UnitModule.PRODUCTIVITY)
class MaintenanceController(private val maintenance: MaintenanceService) {
    @ScopedProjection
    @GetMapping
    fun history(
        @PathVariable plant: String,
        @RequestParam from: LocalDate,
        @RequestParam until: LocalDate,
        @RequestParam(required = false) after: String?,
    ): Page<MaintenanceEntry> = maintenance.history(currentActor(), PlantId(plant), WorkRange(from, until), after)

    @ScopedProjection
    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun record(@PathVariable plant: String, @PathVariable id: UUID, @RequestBody input: Maintenance.Request) =
        maintenance.record(currentActor(), PlantId(plant), id, input)

    @ScopedProjection
    @PutMapping("/{id}/reversal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reverse(@PathVariable plant: String, @PathVariable id: UUID) = maintenance.reverse(currentActor(), PlantId(plant), id)
}
