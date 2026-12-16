package erp.productivity.adapters.web

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.productivity.application.ProductivityQuery
import erp.productivity.application.ProductivityReport
import erp.productivity.application.WorkRange
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@RestController
@RequestMapping("/api/units/{plant}/productivity")
@UnitRoutes(UnitModule.PRODUCTIVITY)
class ProductivityController(private val productivity: ProductivityQuery, private val authorizer: Authorizer) {
    @ScopedProjection
    @GetMapping
    fun report(@PathVariable plant: String, @RequestParam from: LocalDate, @RequestParam until: LocalDate): ProductivityReport {
        val unit = PlantId(plant)
        val actor = currentActor()
        return productivity.report(
            unit,
            authorizer.scope(actor, Permission.PRODUCTIVITY_OPEN, unit),
            authorizer.availableScope(actor, Permission.PRODUCTIVITY_PEOPLE, unit),
            WorkRange(from, until),
        )
    }
}
