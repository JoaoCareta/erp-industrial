package erp.planning.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.planning.api.FortnightView
import erp.planning.application.AssemblyOrder
import erp.planning.application.FortnightQuery
import erp.planning.application.PartPlanning
import erp.planning.application.Replenishment
import erp.planning.application.Restock
import erp.planning.application.SeparationChoices
import erp.planning.application.SeparationService
import erp.planning.domain.Capacity
import erp.planning.domain.PlannedProduct
import erp.planning.domain.RestockQuery
import erp.shared.web.integerAtLeast
import erp.stock.api.Separation
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class SeparateKits(val quantity: JsonNode)

@RestController
@RequestMapping("/api/units/{plant}/planning")
@UnitRoutes(UnitModule.PLANNING)
class PlanningController(
    private val planning: PartPlanning,
    private val choices: SeparationChoices,
    private val separations: SeparationService,
    private val replenishment: Replenishment,
    private val fortnights: FortnightQuery,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun products(access: PlantAccess): List<PlannedProduct> = planning.products(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/capacity")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun capacity(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): Capacity =
        planning.capacity(access.group, access.plant, product, version)

    @ScopedProjection
    @GetMapping("/fortnight")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.STOCK_OPEN)
    fun fortnight(access: PlantAccess): FortnightView = fortnights.fortnight(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/replenishment")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.STOCK_OPEN)
    fun replenishment(
        access: PlantAccess,
        @RequestParam from: LocalDate,
        @RequestParam until: LocalDate,
        @RequestParam(defaultValue = "physical") basis: String,
        @RequestParam material: UUID,
        @RequestParam(required = false) threshold: BigDecimal?,
        @RequestParam(required = false) offset: Int?,
    ): Restock = replenishment.check(access.group, access.plant, material, RestockQuery.of(from, until, basis, threshold, offset))

    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/orders")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun choices(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): List<AssemblyOrder> =
        choices.list(access.group, access.plant, product, version)

    @ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.PLANNING_WRITE)
    fun separate(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody input: SeparateKits): Separation =
        separations.separate(access.group, access.plant, id, key, input.quantity.integerAtLeast(1), access.actor)

    @ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}/cancellation")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.PLANNING_WRITE)
    fun cancel(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID): Separation =
        separations.cancel(access.group, access.plant, id, key, access.actor)
}
