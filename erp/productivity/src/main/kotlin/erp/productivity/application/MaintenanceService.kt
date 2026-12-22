package erp.productivity.application

import erp.access.api.AuditedOperation
import erp.access.api.Authorizer
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.access.api.auditSegment
import erp.productivity.api.MaintenanceRecorded
import erp.productivity.api.MaintenanceReversed
import erp.productivity.domain.Maintenance
import erp.productivity.domain.MaintenanceEntry
import erp.productivity.domain.RecordedMaintenance
import erp.productivity.domain.Stop
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Os lançamentos de manutenção: só se incluem, e o estorno é outro lançamento. */
interface MaintenanceRepository {
    fun find(plant: PlantId, id: UUID): RecordedMaintenance?

    /** As do período, da mais recente para a mais antiga; com [sectors], só as feitas quando a máquina era de um deles. */
    fun page(plant: PlantId, range: WorkRange, sectors: Set<String>?, cursor: String?): Page<MaintenanceEntry>

    /** O nome de quem registrou cada manutenção dos [ids]; a sem conta conhecida fica fora. */
    fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String>

    /** O dia da última manutenção não estornada de cada preventiva. */
    fun lastDone(plant: PlantId): Map<UUID, LocalDate>

    /** O tempo parada das não estornadas do período, por setor e dia. */
    fun stops(plant: PlantId, range: WorkRange): List<Stop>

    fun insert(plant: PlantId, maintenance: Maintenance, sectorId: String, actor: Actor)

    fun reverse(plant: PlantId, id: UUID, actor: Actor)
}

/** As manutenções feitas, no alcance do setor que a máquina tinha, sob o bloqueio da fábrica. */
@Service
class MaintenanceService(
    private val maintenance: MaintenanceRepository,
    private val machines: MachineRepository,
    private val directory: PlantDirectory,
    private val plants: PlantLock,
    private val authorizer: Authorizer,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(readOnly = true)
    fun history(actor: Actor, plant: PlantId, range: WorkRange, cursor: String?): Page<MaintenanceEntry> {
        val open = authorizer.scope(actor, Permission.PRODUCTIVITY_OPEN, plant)
        val maintain = authorizer.availableScope(actor, Permission.PRODUCTIVITY_MAINTAIN, plant)
        return maintenance.page(plant, range, open.sectors.takeUnless { open.unrestricted }, cursor)
            .map { page -> named(plant, open, page).map { row -> row.maintainedIn { maintain.allows(it) } } }
    }

    /** Quem registrou, só no setor em que [open] mostra `productivity.data.people` (achado 18 do manual). */
    private fun named(plant: PlantId, open: RecordScope, page: List<MaintenanceEntry>): List<MaintenanceEntry> {
        val shown = page.filter { open.legacy || open.allowsField(Permission.PRODUCTIVITY_PEOPLE, it.sectorId) }.map { it.id }
        val authors = maintenance.authors(plant, shown)
        return page.map { it.copy(actorName = authors[it.id]) }
    }

    /** O tempo parada sai do setor que a máquina tem agora, e fica nele mesmo que ela mude depois. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun record(actor: Actor, plant: PlantId, id: UUID, request: Maintenance.Request) {
        authorizer.scope(actor, Permission.PRODUCTIVITY_MAINTAIN, plant)
        val done = Maintenance.of(id, request, directory.today(plant))
        plants.lock(plant)
        maintenance.find(plant, id)?.let { return done.requireSameAs(it.maintenance) }
        val machine = machines.machines(plant).find { it.id == done.machineId } ?: notFound(MACHINE_MISSING)
        authorizer.require(actor, Permission.PRODUCTIVITY_MAINTAIN, plant, machine.sectorId)
        done.requirePreventive(machines.preventives(plant).find { it.id == done.preventiveId })
        maintenance.insert(plant, done, machine.sectorId, actor)
        events.publishEvent(MaintenanceRecorded(plant, id, machine.id))
    }

    /** Uma manutenção se estorna uma vez: a repetição responde igual, sem auditar de novo. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverse(actor: Actor, plant: PlantId, id: UUID) {
        authorizer.scope(actor, Permission.PRODUCTIVITY_MAINTAIN, plant)
        plants.lock(plant)
        val recorded = maintenance.find(plant, id) ?: notFound("Manutenção não encontrada")
        authorizer.require(actor, Permission.PRODUCTIVITY_MAINTAIN, plant, recorded.sectorId)
        if (recorded.reversed) return
        maintenance.reverse(plant, id, actor)
        val target = "$plant/$id/${auditSegment(recorded.machine)}"
        audit.record(actor, AuditedOperation.MAINTENANCE_REVERSAL, target, recorded.reversalReason())
        events.publishEvent(MaintenanceReversed(plant, id, recorded.maintenance.machineId))
    }
}
