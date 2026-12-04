package erp.planning.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedProduct
import erp.planning.api.PlanningWeek
import erp.planning.application.AssemblyOrder
import erp.planning.application.PartMoveService
import erp.planning.application.PartPlanning
import erp.planning.application.Replenishment
import erp.planning.application.Restock
import erp.planning.application.SeparationService
import erp.planning.domain.Capacity
import erp.planning.domain.PartEntry
import erp.planning.domain.PartEvent
import erp.planning.domain.PartMove
import erp.planning.domain.PartMoveKind
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Limits
import erp.shared.kernel.Page
import erp.shared.kernel.ensure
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
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** Maior deslocamento de fuso aceito, em minutos (18 horas). */
private const val MAX_OFFSET_MINUTES = 1080

data class PieceMove(val partId: UUID, val kind: String, val quantity: JsonNode, val reason: String, val origin: UUID? = null)

data class SeparateKits(val quantity: JsonNode)

/** Fuso usado quando a interface não informa o deslocamento do navegador. */
private val FACTORY_ZONE: ZoneId = ZoneId.of("America/Sao_Paulo")

@RestController
@RequestMapping("/api/units/{plant}/planning")
@UnitRoutes(UnitModule.PLANNING)
class PlanningController(
    private val sheets: ProductionCatalog,
    private val planning: PartPlanning,
    private val moves: PartMoveService,
    private val separations: SeparationService,
    private val replenishment: Replenishment,
) {
    @ScopedProjection
    @GetMapping("/products")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun products(access: PlantAccess): List<PublishedProduct> = sheets.products(access.group)

    @ScopedProjection
    @GetMapping("/movements")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun history(
        access: PlantAccess,
        @RequestParam(required = false) parts: Set<UUID>?,
        @RequestParam(required = false) after: String?,
    ): Page<PartEntry> = moves.history(access.plant, parts, after)

    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/capacity")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun capacity(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): Capacity =
        planning.capacity(access.group, access.plant, product, version)

    @ScopedProjection
    @PutMapping("/movements/{key}")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.PLANNING_WRITE)
    fun move(access: PlantAccess, @PathVariable key: UUID, @RequestBody input: PieceMove): PartEvent {
        val quantity = input.quantity.integerAtLeast(1)
        val reason = input.reason.trim()
        ensure(reason.length in 1..Limits.NOTE) { "Informe um motivo de até ${Limits.NOTE} caracteres" }
        val move = PartMove(key, input.partId, PartMoveKind.parse(input.kind), quantity, reason, input.origin)
        return moves.move(access.group, access.plant, move, access.actor)
    }

    @ScopedProjection
    @GetMapping("/weekly")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.STOCK_OPEN)
    fun weekly(access: PlantAccess): PlanningWeek = planning.week(access.group, access.plant)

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
    ): Restock {
        ensure(
            from <= until && basis in setOf("physical", "available") && (threshold == null || threshold.signum() >= 0) &&
                (offset == null || offset in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES),
        ) { "Confira o período, a base e o limite da reposição" }
        BusinessDate.period(from, until)
        val zone = offset?.let { ZoneOffset.ofTotalSeconds(it * 60) } ?: FACTORY_ZONE
        return replenishment.check(access.group, access.plant, material, from..until, zone, basis == "available", threshold)
    }

    @ScopedProjection
    @GetMapping("/products/{product}/versions/{version}/orders")
    @RequiresAction(Permission.PLANNING_OPEN)
    fun choices(access: PlantAccess, @PathVariable product: UUID, @PathVariable version: Int): List<AssemblyOrder> =
        separations.choices(access.plant, product, version)

    @ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.PLANNING_WRITE)
    fun separate(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID, @RequestBody input: SeparateKits): Separation =
        separations.separate(access.group, access.plant, id, key, input.quantity.integerAtLeast(1), access.actor)

    @ScopedProjection
    @PutMapping("/orders/{id}/separations/{key}/cancellation")
    @RequiresAction(Permission.PLANNING_OPEN, Permission.PLANNING_WRITE)
    fun cancel(access: PlantAccess, @PathVariable id: UUID, @PathVariable key: UUID): Separation =
        separations.cancel(access.plant, id, key, access.actor)
}
