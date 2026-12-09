package erp.production.adapters.web

import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.production.application.OrderConsumption
import erp.production.domain.ConsumptionSummary
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Economia, excesso e economia líquida da OS por material e etapa (Economia). */
@RestController
@RequestMapping("/api/units/{plant}/production-orders")
@UnitRoutes(UnitModule.ORDERS)
class OrderConsumptionController(private val economy: OrderConsumption) {
    @ScopedProjection
    @GetMapping("/{id}/consumption")
    fun consumption(@PathVariable plant: String, @PathVariable id: UUID): ConsumptionSummary =
        economy.summary(currentActor(), PlantId(plant), id)
}
