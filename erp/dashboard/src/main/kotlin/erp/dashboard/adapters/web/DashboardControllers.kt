package erp.dashboard.adapters.web

import erp.access.api.Permission
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.access.api.UnitModule
import erp.access.api.UnitRoutes
import erp.dashboard.application.ChangeNotifier
import erp.dashboard.application.CurrentRows
import erp.dashboard.application.CurrentSituation
import erp.dashboard.application.CurrentStages
import erp.dashboard.application.ManagementPeriod
import erp.dashboard.application.ManagementQuery
import erp.dashboard.application.ShiftEvent
import erp.dashboard.application.ShiftQuery
import erp.dashboard.application.StockAlertRow
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.PanelWaits
import erp.outsourcing.api.ServiceGroup
import erp.planning.api.AssemblyOption
import erp.planning.api.FortnightView
import erp.planning.api.PlanningFortnight
import erp.production.api.StageTotal
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.web.currentActor
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.async.DeferredResult
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class FactoryRevision(val revision: UUID = UUID.randomUUID())

/**
 * Revisão opaca por fábrica consultada nesta instância. A espera longa deixa livres a conexão JDBC e a thread do servidor;
 * quem espera, quem recebe na hora e quem passa dos limites (409) decide [PanelWaits].
 * ponytail: memória local da instância; com mais de uma instância, trocar por um canal compartilhado (por exemplo, LISTEN do banco).
 */
@Component
class FactoryChanges : ChangeNotifier {
    private val channels = ConcurrentHashMap<PlantId, PanelWaits<DeferredResult<FactoryRevision>>>()

    fun listen(plant: PlantId, after: UUID?, actor: Actor): DeferredResult<FactoryRevision> {
        val waits = channels.computeIfAbsent(plant) { PanelWaits(UUID.randomUUID()) }
        synchronized(waits) {
            val result = DeferredResult<FactoryRevision>(WAIT_MILLIS, FactoryRevision(waits.current))
            result.onCompletion { synchronized(waits) { waits.leave(result) } }
            waits.join(result, after, actor)?.let { result.setResult(FactoryRevision(it)) }
            return result
        }
    }

    override fun changed(plant: PlantId) {
        val waits = channels[plant] ?: return
        val next = FactoryRevision()
        val listeners = synchronized(waits) { waits.advance(next.revision) }
        listeners.forEach { it.setResult(next) }
    }

    companion object {
        private const val WAIT_MILLIS = 25_000L
    }
}

@RestController
@RequestMapping("/api/units/{plant}/dashboard")
@UnitRoutes(UnitModule.DASHBOARD)
class DashboardController(private val shifts: ShiftQuery, private val management: ManagementQuery, private val changes: FactoryChanges) {
    @ScopedProjection
    @GetMapping
    fun events(
        @PathVariable plant: String,
        @RequestParam from: LocalDate,
        @RequestParam until: LocalDate,
        @RequestParam(required = false) offset: Int?,
    ): List<ShiftEvent> = shifts.events(currentActor(), PlantId(plant), from, until, offset)

    @ScopedProjection
    @GetMapping("/changes")
    @RequiresAction(Permission.DASHBOARD_OPEN)
    fun changes(access: PlantAccess, @RequestParam(required = false) after: UUID?): DeferredResult<FactoryRevision> =
        changes.listen(access.plant, after, access.actor)

    /** A métrica escolhida exige também a leitura do módulo de origem e, em política gerenciada, o campo financeiro do Painel. */
    @ScopedProjection
    @GetMapping("/management/{metric}")
    @RequiresAction(Permission.DASHBOARD_OPEN, Permission.DASHBOARD_MANAGEMENT)
    fun management(
        access: PlantAccess,
        @PathVariable metric: String,
        @RequestParam from: LocalDate,
        @RequestParam until: LocalDate,
    ): ManagementPeriod = management.period(access.actor, access.plant, ManagementMetric.parse(metric), from, until)
}

@RestController
@RequestMapping("/api/units/{plant}/dashboard/current")
@UnitRoutes(UnitModule.DASHBOARD)
class CurrentDashboardController(
    private val current: CurrentSituation,
    private val stages: CurrentStages,
    private val fortnights: PlanningFortnight,
) {
    @ScopedProjection
    @GetMapping("/fortnight")
    @RequiresAction(Permission.DASHBOARD_OPEN, Permission.PLANNING_OPEN, Permission.STOCK_OPEN)
    fun fortnight(access: PlantAccess): FortnightView = fortnights.fortnight(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/stages")
    fun stages(@PathVariable plant: String): CurrentRows<StageTotal> = stages.stages(currentActor(), PlantId(plant))

    @ScopedProjection
    @GetMapping("/assembly")
    @RequiresAction(Permission.DASHBOARD_OPEN, Permission.PLANNING_OPEN)
    fun assembly(access: PlantAccess): CurrentRows<AssemblyOption> = current.assembly(access.group, access.plant)

    @ScopedProjection
    @GetMapping("/outsourcing")
    @RequiresAction(Permission.DASHBOARD_OPEN, Permission.OUTSOURCING_OPEN)
    fun outsourcing(access: PlantAccess): CurrentRows<ServiceGroup> = current.outsourcing(access.plant)

    @ScopedProjection
    @GetMapping("/stock-alerts")
    @RequiresAction(Permission.DASHBOARD_OPEN, Permission.STOCK_OPEN)
    fun stockAlerts(access: PlantAccess): CurrentRows<StockAlertRow> = current.stockAlerts(access.plant)
}
