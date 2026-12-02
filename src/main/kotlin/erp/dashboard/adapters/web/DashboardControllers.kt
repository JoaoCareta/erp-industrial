package erp.dashboard.adapters.web

import erp.access.api.Actions
import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.RequiresAction
import erp.access.api.ScopedProjection
import erp.dashboard.application.ChangeNotifier
import erp.dashboard.application.CurrentRows
import erp.dashboard.application.CurrentSituation
import erp.dashboard.application.ManagementPeriod
import erp.dashboard.application.ManagementQuery
import erp.dashboard.application.ShiftEvent
import erp.dashboard.application.ShiftQuery
import erp.dashboard.domain.ManagementMetric
import erp.outsourcing.api.ServiceGroup
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningWeek
import erp.production.api.StageTotal
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensureNotNull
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
 * Revisão opaca por fábrica consultada nesta instância. A espera longa deixa livres a conexão JDBC e a thread do servidor.
 * ponytail: memória local da instância; com mais de uma instância, trocar por um canal compartilhado (por exemplo, LISTEN do banco).
 */
@Component
class FactoryChanges : ChangeNotifier {
    private class Channel {
        var current = FactoryRevision()
        val waiting = mutableSetOf<DeferredResult<FactoryRevision>>()
    }

    private val channels = ConcurrentHashMap<PlantId, Channel>()

    fun listen(plant: PlantId, after: UUID?): DeferredResult<FactoryRevision> {
        val channel = channels.computeIfAbsent(plant) { Channel() }
        synchronized(channel) {
            val result = DeferredResult<FactoryRevision>(WAIT_MILLIS, channel.current)
            if (after == channel.current.revision) {
                channel.waiting.add(result)
                result.onCompletion { synchronized(channel) { channel.waiting.remove(result) } }
            } else {
                result.setResult(channel.current)
            }
            return result
        }
    }

    override fun changed(plant: PlantId) {
        val channel = channels[plant] ?: return
        val next = FactoryRevision()
        val listeners = synchronized(channel) {
            channel.current = next
            channel.waiting.toList().also { channel.waiting.clear() }
        }
        listeners.forEach { it.setResult(next) }
    }

    private companion object {
        const val WAIT_MILLIS = 25_000L
    }
}

@RestController
@RequestMapping("/api/units/{plant}/dashboard")
class DashboardController(
    private val shifts: ShiftQuery,
    private val management: ManagementQuery,
    private val changes: FactoryChanges,
    private val authorizer: Authorizer,
) {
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
    @RequiresAction(Actions.DASHBOARD_READ)
    fun changes(access: PlantAccess, @RequestParam(required = false) after: UUID?): DeferredResult<FactoryRevision> =
        changes.listen(access.plant, after)

    /** A métrica escolhida exige também a leitura do módulo de origem e, em política gerenciada, o campo financeiro do Painel. */
    @ScopedProjection
    @GetMapping("/management/{metric}")
    @RequiresAction(Actions.DASHBOARD_READ, Actions.DASHBOARD_MANAGEMENT)
    fun management(
        access: PlantAccess,
        @PathVariable metric: String,
        @RequestParam from: LocalDate,
        @RequestParam until: LocalDate,
    ): ManagementPeriod {
        val chosen = ensureNotNull(ManagementMetric.parse(metric)) { "Métrica gerencial desconhecida" }
        authorizer.require(access.actor, chosen.readAction, access.plant)
        if (authorizer.managed(access.actor, access.plant)) authorizer.require(access.actor, chosen.dashboardField, access.plant)
        return management.period(access.plant.value, chosen, from, until)
    }
}

@RestController
@RequestMapping("/api/units/{plant}/dashboard/current")
class CurrentDashboardController(private val current: CurrentSituation) {
    @ScopedProjection
    @GetMapping("/materials")
    @RequiresAction(Actions.DASHBOARD_READ, Actions.PLANNING_READ, Actions.STOCK_READ)
    fun materials(access: PlantAccess): PlanningWeek = current.materials(access.group, access.plant.value)

    @ScopedProjection
    @GetMapping("/stages")
    fun stages(@PathVariable plant: String): CurrentRows<StageTotal> = current.stages(currentActor(), PlantId(plant))

    @ScopedProjection
    @GetMapping("/assembly")
    @RequiresAction(Actions.DASHBOARD_READ, Actions.PLANNING_READ)
    fun assembly(access: PlantAccess): CurrentRows<AssemblyOption> = current.assembly(access.group, access.plant.value)

    @ScopedProjection
    @GetMapping("/outsourcing")
    @RequiresAction(Actions.DASHBOARD_READ, Actions.OUTSOURCING_READ)
    fun outsourcing(access: PlantAccess): CurrentRows<ServiceGroup> = current.outsourcing(access.plant.value)
}
