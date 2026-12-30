package erp.productivity.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.PlantSectors
import erp.productivity.api.MachineChanged
import erp.productivity.domain.Machine
import erp.productivity.domain.MachineView
import erp.productivity.domain.Machinery
import erp.productivity.domain.Preventive
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

internal const val MACHINE_MISSING = "Máquina não encontrada. Ela pode ter sido excluída"
private const val PREVENTIVE_MISSING = "Preventiva não encontrada. Ela pode ter sido excluída"

data class SectorOption(val id: String, val name: String)

/** As máquinas que a pessoa vê, os setores em que ela cadastra máquinas e o dia corrente da fábrica. */
data class MachineBoard(val machines: List<MachineView>, val sectors: List<SectorOption>, val today: LocalDate)

/** As máquinas em uso e as preventivas delas; a excluída só volta no histórico das manutenções. */
interface MachineRepository {
    fun machines(plant: PlantId): List<Machine>

    fun preventives(plant: PlantId): List<Preventive>

    /** A chave é de uma máquina ou preventiva da fábrica, em uso ou excluída. */
    fun taken(plant: PlantId, id: UUID): Boolean

    /** Inclui ou altera, com a revisão que vem no cadastro. */
    fun save(plant: PlantId, machine: Machine)

    fun save(plant: PlantId, preventive: Preventive)

    /** Tira a máquina das listas, com as preventivas dela. */
    fun removeMachine(plant: PlantId, id: UUID)

    fun removePreventive(plant: PlantId, id: UUID)
}

/** O cadastro das máquinas e das preventivas, cada uma no alcance do setor dela, sob o bloqueio da fábrica. */
@Service
class MachineService(
    private val machines: MachineRepository,
    private val maintenance: MaintenanceRepository,
    private val sectors: PlantSectors,
    private val directory: PlantDirectory,
    private val plants: PlantLock,
    private val authorizer: Authorizer,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(actor: Actor, plant: PlantId): MachineBoard {
        val open = authorizer.scope(actor, Permission.PRODUCTIVITY_OPEN, plant)
        val maintain = authorizer.availableScope(actor, Permission.PRODUCTIVITY_MAINTAIN, plant)
        val edit = authorizer.availableScope(actor, Permission.PRODUCTIVITY_MACHINES, plant)
        val known = sectors.sectors(plant)
        val today = directory.today(plant)
        val views = Machinery(machines.machines(plant), machines.preventives(plant), maintenance.lastDone(plant))
            .views(known.associate { it.id to it.name }, today)
        return MachineBoard(
            views.filter { open.reaches(it.sectorId) }.map { row -> row.allowing({ maintain.reaches(it) }, { edit.reaches(it) }) },
            known.filter { edit.allows(it.id) }.map { SectorOption(it.id, it.name) },
            today,
        )
    }

    /** Cadastra a máquina ou a altera sobre a [revision] que a tela mostrava; quem a muda de setor precisa alcançar os dois. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun save(actor: Actor, plant: PlantId, id: UUID, name: String, sectorId: String, revision: Int? = null) {
        lock(actor, plant)
        val active = machines.machines(plant)
        val typed = Machine.of(id, name, sectorId, sectors.sectors(plant).map { it.id }.toSet())
        val before = inUse(plant, id, active)
        requireSector(actor, plant, before ?: typed)
        requireSector(actor, plant, typed)
        val machine = typed.over(before, revision) ?: return
        machine.requireFreeName(active)
        machines.save(plant, machine)
        events.publishEvent(MachineChanged(plant, id))
    }

    /** Repetir a exclusão não muda nada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun remove(actor: Actor, plant: PlantId, id: UUID) {
        lock(actor, plant)
        val machine = machines.machines(plant).find { it.id == id } ?: return
        requireSector(actor, plant, machine)
        machines.removeMachine(plant, id)
        events.publishEvent(MachineChanged(plant, id))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun savePreventive(actor: Actor, plant: PlantId, machineId: UUID, id: UUID, request: Preventive.Request) {
        requireMachine(actor, plant, machineId)
        val active = preventives(plant, machineId)
        val typed = Preventive.of(id, machineId, request, directory.today(plant))
        val before = active.find { it.id == id } ?: unused(plant, id, PREVENTIVE_MISSING)
        val preventive = typed.over(before, request.revision) ?: return
        preventive.requireFreeService(active)
        machines.save(plant, preventive)
        events.publishEvent(MachineChanged(plant, machineId))
    }

    /** Repetir a exclusão não muda nada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun removePreventive(actor: Actor, plant: PlantId, machineId: UUID, id: UUID) {
        requireMachine(actor, plant, machineId)
        if (preventives(plant, machineId).none { it.id == id }) return
        machines.removePreventive(plant, id)
        events.publishEvent(MachineChanged(plant, machineId))
    }

    private fun preventives(plant: PlantId, machineId: UUID) = machines.preventives(plant).filter { it.machineId == machineId }

    /** Bloqueia a fábrica, depois de conferir que a pessoa cadastra máquinas em algum setor. */
    private fun lock(actor: Actor, plant: PlantId) {
        authorizer.scope(actor, Permission.PRODUCTIVITY_MACHINES, plant)
        plants.lock(plant)
    }

    private fun requireSector(actor: Actor, plant: PlantId, machine: Machine) {
        authorizer.require(actor, Permission.PRODUCTIVITY_MACHINES, plant, machine.sectorId)
    }

    /** Bloqueia a fábrica e exige a máquina em uso num setor em que a pessoa cadastra máquinas. */
    private fun requireMachine(actor: Actor, plant: PlantId, id: UUID) {
        lock(actor, plant)
        requireSector(actor, plant, machines.machines(plant).find { it.id == id } ?: notFound(MACHINE_MISSING))
    }

    private fun inUse(plant: PlantId, id: UUID, active: List<Machine>) = active.find { it.id == id } ?: unused(plant, id, MACHINE_MISSING)

    /** Nulo na chave nova; a de um cadastro excluído, ou de outro, não volta. */
    private fun unused(plant: PlantId, id: UUID, missing: String): Nothing? = if (machines.taken(plant, id)) notFound(missing) else null
}
