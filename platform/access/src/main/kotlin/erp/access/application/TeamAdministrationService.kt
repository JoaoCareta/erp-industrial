package erp.access.application

import erp.access.api.PlantSector
import erp.access.api.PlantSectors
import erp.access.domain.AdminTeam
import erp.access.domain.AuditAction
import erp.access.domain.Decision
import erp.access.domain.JoiningMember
import erp.access.domain.MembershipChange
import erp.access.domain.PersonRule
import erp.access.domain.Sector
import erp.access.domain.SectorChange
import erp.access.domain.SectorInput
import erp.access.domain.TeamInput
import erp.access.domain.changed
import erp.access.domain.replayedCreation
import erp.access.domain.requireRevision
import erp.access.domain.requireSectorUnused
import erp.access.domain.teamChanges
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
    private val policies: PolicyRepository,
    private val sectors: PlantSectors,
    private val schedules: TeamSchedules,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createTeam(actor: Actor, plant: PlantId, input: TeamInput): AdminTeam {
        val id = input.id ?: UUID.randomUUID()
        gate.lockedGroup(actor, plant)
        input.validate(gate.sectorIds(plant))
        schedules.validate(plant, input)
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
        schedules.validate(plant, input)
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
        schedules.end(plant, team)
        teams.removeTeam(plant, id)
        gate.done(actor, AuditAction.TEAM_REMOVE, plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createSector(actor: Actor, plant: PlantId, input: SectorInput): PlantSector {
        gate.lockedGroup(actor, plant)
        input.validate()
        if (input.isNewAmong(policies.sectors(plant), teams.sectorKey(plant, input.code))) {
            teams.createSector(plant, Sector(input.code, input.trimmedName, input.productionStep), input.id)
            gate.done(actor, AuditAction.SECTOR_CREATE, plant, input.code, input.trimmedName)
        }
        return sector(plant, input.code)
    }

    /** Troca as marcas e os parâmetros do setor; a troca que nada muda devolve o setor sem gravar, auditar nem publicar. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateSector(actor: Actor, plant: PlantId, id: String, change: SectorChange): PlantSector {
        gate.lockedGroup(actor, plant)
        val sector = sector(plant, id)
        val changed = sector.changed(change) ?: return sector
        teams.updateSector(plant, changed)
        val parameters = changed.parameters.joinToString(",") { "${it.name}:${it.kind}" }
        gate.done(
            actor,
            AuditAction.SECTOR_UPDATE,
            plant,
            id,
            "productionStep=${changed.productionStep};cutting=${changed.cutting};parameters=$parameters",
        )
        return changed
    }

    private fun sector(plant: PlantId, id: String) = sectors.sectors(plant).find { it.id == id } ?: notFound("Setor não encontrado")

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteSector(actor: Actor, plant: PlantId, id: String) {
        gate.lockedGroup(actor, plant)
        if (id !in gate.sectorIds(plant)) notFound("Setor não encontrado")
        requireSectorUnused(teams.sectorInUse(plant, id))
        teams.removeSector(plant, id)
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
        schedules.save(plant, id, input, existing)
        setMembers(plant, id, MembershipChange.between(existing?.memberIds.orEmpty(), input.memberIds), members)
        gate.logRules(actor, plant, id, existing?.asRules().orEmpty(), input.rights.map { PersonRule(it, input.sectorId, Decision.ALLOW) })
        val action = if (existing == null) AuditAction.TEAM_CREATE else AuditAction.TEAM_UPDATE
        gate.done(actor, action, plant, id, teamChanges(existing, input))
        return team(plant, id)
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
