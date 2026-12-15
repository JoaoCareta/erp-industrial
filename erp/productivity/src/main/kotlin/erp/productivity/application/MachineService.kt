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
import erp.shared.kernel.forbidden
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
            views.filter { open.reaches(it.sectorId) }
                .map { it.copy(canMaintain = maintain.reaches(it.sectorId), canEdit = edit.reaches(it.sectorId)) },
            known.filter { edit.allows(it.id) }.map { SectorOption(it.id, it.name) },
            today,
        )
    }

    /** Cadastra a máquina ou a altera; quem a muda de setor precisa alcançar os dois. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun save(actor: Actor, plant: PlantId, id: UUID, name: String, sectorId: String) {
        val scope = authorizer.scope(actor, Permission.PRODUCTIVITY_MACHINES, plant)
        plants.lock(plant)
        val active = machines.machines(plant)
        val machine = Machine.of(id, name, sectorId, sectors.sectors(plant).map { it.id }.toSet())
        val before = active.find { it.id == id } ?: unused(plant, id, MACHINE_MISSING)
        if (!listOfNotNull(before, machine).all { scope.allows(it.sectorId) }) forbidden()
        if (before == machine) return
        machine.requireFreeName(active)
        machines.save(plant, machine)
        events.publishEvent(MachineChanged(plant, id))
    }

    /** Repetir a exclusão não muda nada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun remove(actor: Actor, plant: PlantId, id: UUID) {
        val scope = authorizer.scope(actor, Permission.PRODUCTIVITY_MACHINES, plant)
        plants.lock(plant)
        val machine = machines.machines(plant).find { it.id == id } ?: return
        if (!scope.allows(machine.sectorId)) forbidden()
        machines.removeMachine(plant, id)
        events.publishEvent(MachineChanged(plant, id))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun savePreventive(actor: Actor, plant: PlantId, machineId: UUID, id: UUID, request: Preventive.Request) {
        requireMachine(actor, plant, machineId)
        val active = machines.preventives(plant)
        val preventive = Preventive.of(id, machineId, request, directory.today(plant))
        val before = active.find { it.id == id && it.machineId == machineId } ?: unused(plant, id, PREVENTIVE_MISSING)
        if (before == preventive) return
        preventive.requireFreeService(active)
        machines.save(plant, preventive)
        events.publishEvent(MachineChanged(plant, machineId))
    }

    /** Repetir a exclusão não muda nada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun removePreventive(actor: Actor, plant: PlantId, machineId: UUID, id: UUID) {
        requireMachine(actor, plant, machineId)
        if (machines.preventives(plant).none { it.id == id && it.machineId == machineId }) return
        machines.removePreventive(plant, id)
        events.publishEvent(MachineChanged(plant, machineId))
    }

    /** Bloqueia a fábrica e exige a máquina em uso num setor em que a pessoa cadastra máquinas. */
    private fun requireMachine(actor: Actor, plant: PlantId, id: UUID) {
        val scope = authorizer.scope(actor, Permission.PRODUCTIVITY_MACHINES, plant)
        plants.lock(plant)
        val machine = machines.machines(plant).find { it.id == id } ?: notFound(MACHINE_MISSING)
        if (!scope.allows(machine.sectorId)) forbidden()
    }

    /** Nulo na chave nova; a de um cadastro excluído, ou de outro, não volta. */
    private fun unused(plant: PlantId, id: UUID, missing: String): Nothing? = if (machines.taken(plant, id)) notFound(missing) else null
}
