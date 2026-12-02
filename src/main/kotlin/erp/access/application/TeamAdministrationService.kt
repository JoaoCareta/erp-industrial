package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AdminTeam
import erp.access.domain.Decision
import erp.access.domain.PersonRule
import erp.access.domain.Sector
import erp.access.domain.SectorInput
import erp.access.domain.TeamInput
import erp.access.domain.requireRevision
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Administração das equipes da fábrica: um setor, direitos herdados pelos integrantes e uma revisão por ficha. */
@Service
class TeamAdministrationService(
    private val gate: AdministrationGate,
    private val teams: TeamRepository,
    private val personPolicies: PersonPolicyRepository,
    private val policies: PolicyRepository,
    private val audit: AuditLog,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createTeam(actor: Actor, plant: PlantId, input: TeamInput): AdminTeam {
        val id = input.id ?: UUID.randomUUID()
        gate.lockedGroup(actor, plant)
        input.validate(gate.sectorIds(plant))
        val existing = teams.team(plant, id)
        if (existing != null) {
            if (existing.replays(input)) return existing
            staleRecord()
        }
        val members = input.memberIds.associateWith { gate.person(plant, it) }
        teams.createTeam(plant, id, input.sectorId, input.trimmedName)
        return saved(actor, plant, id, input, null, members)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateTeam(actor: Actor, plant: PlantId, id: UUID, input: TeamInput): AdminTeam {
        gate.lockedGroup(actor, plant)
        input.validate(gate.sectorIds(plant))
        val existing = teams.team(plant, id)
        val members = input.memberIds.associateWith { gate.person(plant, it) }
        requireRevision(existing?.revision ?: notFound("Equipe não encontrada"), input.revision)
        teams.updateTeam(plant, id, input.sectorId, input.trimmedName)
        return saved(actor, plant, id, input, existing, members)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteTeam(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        requireRevision((teams.team(plant, id) ?: notFound("Equipe não encontrada")).revision, revision)
        teams.removeTeam(plant, id)
        gate.log(actor, "team.remove", plant, id)
        gate.changed(plant)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createSector(actor: Actor, plant: PlantId, input: SectorInput): Sector {
        gate.lockedGroup(actor, plant)
        input.validate()
        val sectors = policies.sectors(plant)
        sectors.find { it.id == input.id && it.name == input.trimmedName }?.let { return it }
        ensureNoConflict(sectors.none { it.id == input.id || it.name.equals(input.trimmedName, ignoreCase = true) }) {
            "Já existe um setor com esse nome"
        }
        teams.createSector(plant, input.id, input.trimmedName)
        audit.record(actor.subject, "sector.create", "$plant/${input.id}", "allowed", input.trimmedName)
        gate.changed(plant)
        return Sector(input.id, input.trimmedName)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteSector(actor: Actor, plant: PlantId, id: String) {
        gate.lockedGroup(actor, plant)
        if (id !in gate.sectorIds(plant)) throw DomainError.NotFound("Setor não encontrado")
        ensureNoConflict(!teams.sectorInUse(plant, id)) { "Setor em uso por equipes ou regras pessoais" }
        teams.removeSector(plant, id)
        audit.record(actor.subject, "sector.remove", "$plant/$id", "allowed", "Administração do ERP")
        gate.changed(plant)
    }

    private fun saved(
        actor: Actor,
        plant: PlantId,
        id: UUID,
        input: TeamInput,
        existing: AdminTeam?,
        members: Map<UUID, AdminPerson>,
    ): AdminTeam {
        teams.replaceRights(id, input.rights)
        val before = existing?.memberIds.orEmpty()
        for (account in before - input.memberIds) teams.removeMember(plant, id, account)
        for (account in input.memberIds - before) {
            // A primeira equipe torna a conta gerenciada, preservando revisão, perfil e regras legadas.
            if (!personPolicies.hasPolicy(plant, account)) {
                val legacy = members.getValue(account)
                personPolicies.createPolicy(plant, account, legacy.administrator, legacy.revision)
                personPolicies.replaceRules(plant, account, legacy.rules)
            }
            teams.addMember(plant, id, account)
        }
        for (account in (before - input.memberIds) + (input.memberIds - before)) personPolicies.advancePolicy(plant, account)
        gate.logRules(actor, plant, id, existing?.asRules().orEmpty(), input.rights.map { PersonRule(it, input.sectorId, Decision.ALLOW) })
        gate.log(actor, if (existing == null) "team.create" else "team.update", plant, id)
        gate.changed(plant)
        return teams.team(plant, id) ?: notFound("Equipe não encontrada")
    }
}
