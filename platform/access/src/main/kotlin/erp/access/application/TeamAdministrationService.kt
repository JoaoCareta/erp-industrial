package erp.access.application

import erp.access.api.PlantDirectory
import erp.access.domain.AdminTeam
import erp.access.domain.AuditAction
import erp.access.domain.Decision
import erp.access.domain.JoiningMember
import erp.access.domain.MembershipChange
import erp.access.domain.PersonRule
import erp.access.domain.TeamInput
import erp.access.domain.replayedCreation
import erp.access.domain.requireRevision
import erp.access.domain.requireSectorUnused
import erp.access.domain.scheduleToSave
import erp.access.domain.teamChanges
import erp.plant.api.PlantSector
import erp.plant.api.ScheduleRegistry
import erp.plant.api.SectorChange
import erp.plant.api.SectorInput
import erp.plant.api.SectorRegistry
import erp.plant.api.SectorSchedule
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

private const val TEAM_MISSING = "Equipe não encontrada"

/** Administração das equipes da fábrica: um setor, direitos herdados pelos integrantes e uma revisão por ficha. */
@Service
class TeamAdministrationService(
    private val gate: AdministrationGate,
    private val teams: TeamRepository,
    private val personPolicies: PersonPolicyRepository,
    private val sectors: SectorRegistry,
    private val schedules: ScheduleRegistry,
    private val directory: PlantDirectory,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createTeam(actor: Actor, plant: PlantId, input: TeamInput): AdminTeam {
        val id = input.id ?: UUID.randomUUID()
        gate.lockedGroup(actor, plant)
        input.validate(gate.sectorIds(plant))
        schedules.validate(input.schedule, directory.today(plant))
        replayedCreation(teams.team(plant, id), teams.idTaken(id)) { it.replays(input) }?.let { return it }
        input.requireFreeName(id, teams.teams(plant))
        val members = gate.members(plant, input.memberIds)
        teams.createTeam(plant, id, input.sectorId, input.trimmedName)
        return saved(actor, plant, id, input, null, members)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateTeam(actor: Actor, plant: PlantId, id: UUID, input: TeamInput): AdminTeam {
        gate.lockedGroup(actor, plant)
        input.validate(gate.sectorIds(plant))
        schedules.validate(input.schedule, directory.today(plant))
        val existing = teams.team(plant, id)
        val members = gate.members(plant, input.memberIds)
        requireRevision(existing?.revision ?: notFound(TEAM_MISSING), input.revision)
        input.requireFreeName(id, teams.teams(plant))
        teams.updateTeam(plant, id, input.sectorId, input.trimmedName)
        return saved(actor, plant, id, input, existing, members)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteTeam(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        val team = team(plant, id)
        requireRevision(team.revision, revision)
        team.schedule?.let { schedules.end(plant, SectorSchedule(id, team.sectorId, it), directory.today(plant)) }
        teams.removeTeam(plant, id)
        gate.done(actor, AuditAction.TEAM_REMOVE, plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createSector(actor: Actor, plant: PlantId, input: SectorInput): PlantSector {
        gate.lockedGroup(actor, plant)
        val (sector, created) = sectors.create(plant, input)
        if (created) gate.done(actor, AuditAction.SECTOR_CREATE, plant, sector.id, sector.name)
        return sector
    }

    /** Troca a marca e os parâmetros do setor; a troca que nada muda devolve o setor sem gravar, auditar nem publicar. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateSector(actor: Actor, plant: PlantId, id: String, change: SectorChange): PlantSector {
        gate.lockedGroup(actor, plant)
        val (sector, changed) = sectors.update(plant, id, change)
        if (changed) {
            val parameters = sector.parameters.joinToString(",") { "${it.name}:${it.kind}" }
            gate.done(actor, AuditAction.SECTOR_UPDATE, plant, id, "productionStep=${sector.productionStep};parameters=$parameters")
        }
        return sector
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteSector(actor: Actor, plant: PlantId, id: String) {
        gate.lockedGroup(actor, plant)
        if (id !in gate.sectorIds(plant)) notFound("Setor não encontrado")
        requireSectorUnused(teams.sectorUsage(plant)[id])
        sectors.remove(plant, id)
        gate.done(actor, AuditAction.SECTOR_REMOVE, plant, id)
    }

    private fun saved(
        actor: Actor,
        plant: PlantId,
        id: UUID,
        input: TeamInput,
        existing: AdminTeam?,
        members: Map<UUID, JoiningMember>,
    ): AdminTeam {
        teams.replaceRights(id, input.rights)
        saveSchedule(plant, id, input, existing)
        setMembers(plant, id, MembershipChange.between(existing?.memberIds.orEmpty(), input.memberIds), members)
        gate.logRules(actor, plant, id, existing?.asRules().orEmpty(), input.rights.map { PersonRule(it, input.sectorId, Decision.ALLOW) })
        val action = if (existing == null) AuditAction.TEAM_CREATE else AuditAction.TEAM_UPDATE
        gate.done(actor, action, plant, id, teamChanges(existing, input))
        return team(plant, id)
    }

    private fun saveSchedule(plant: PlantId, id: UUID, input: TeamInput, existing: AdminTeam?) {
        val today = directory.today(plant)
        val next = input.scheduleToSave(existing, today) ?: return
        schedules.save(plant, SectorSchedule(id, input.sectorId, next), existing?.sectorId == input.sectorId, today)
    }

    /** Tira os que saíram, põe os que entraram e avança a política de cada conta que mudou. */
    private fun setMembers(plant: PlantId, id: UUID, change: MembershipChange, members: Map<UUID, JoiningMember>) {
        for (account in change.removed) teams.removeMember(plant, id, account)
        join(plant, id, change.added, members)
        for (account in change.changed) personPolicies.advancePolicy(plant, account)
    }

    /** A primeira equipe torna a conta gerenciada, preservando revisão, perfil e regras legadas. */
    private fun join(plant: PlantId, id: UUID, accounts: Set<UUID>, members: Map<UUID, JoiningMember>) {
        for (account in accounts) {
            val member = members.getValue(account)
            if (!member.managed) {
                personPolicies.createPolicy(plant, account, member.administrator, member.revision)
                personPolicies.replaceRules(plant, account, member.rules)
            }
            teams.addMember(plant, id, account)
        }
    }

    private fun team(plant: PlantId, id: UUID): AdminTeam = teams.team(plant, id) ?: notFound(TEAM_MISSING)
}
