package erp.costs.adapters.web

import erp.access.api.Actions
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.costs.application.CostingService
import erp.costs.application.InternalCostService
import erp.costs.domain.Estimate
import erp.costs.domain.InternalEstimate
import erp.costs.domain.InternalValuation
import erp.costs.domain.Quote
import erp.engineering.api.PublishedProduct
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/units/{plant}/costs")
class CostingController(private val costing: CostingService) {
    @GetMapping("/products")
    @RequiresAction(Actions.COSTS_READ)
    fun products(access: PlantAccess): List<PublishedProduct> = costing.products(access.group)

    @GetMapping("/products/{product}/versions/{version}/stages")
    @RequiresAction(Actions.COSTS_READ)
    fun stages(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): List<String> =
        costing.stages(access.group, product, version)

    @PostMapping("/products/{product}/versions/{version}/simulation")
    @RequiresAction(Actions.COSTS_READ)
    fun simulate(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int, @RequestBody input: Estimate): Quote =
        costing.simulate(access.group, access.plant.value, product, version, input)
}

@RestController
@RequestMapping("/api/units/{plant}/costs/internal-orders/{id}")
class InternalCostController(private val costs: InternalCostService) {
    @GetMapping
    @RequiresAction(Actions.COSTS_READ)
    fun read(access: PlantAccess, @PathVariable id: UUID): InternalValuation = costs.read(access.plant.value, id)

    @PutMapping("/estimate")
    @RequiresAction(Actions.COSTS_READ, Actions.PRODUCTION_CLOSE)
    fun estimate(access: PlantAccess, @PathVariable id: UUID, @RequestBody input: InternalEstimate): InternalValuation =
        costs.estimate(access.plant.value, id, input, access.actor)
}
