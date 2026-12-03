package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AuditAction
import erp.access.domain.PersonInput
import erp.access.domain.requireRevision
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensure
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Administração de pessoas da fábrica. Cada ficha tem uma revisão; editar com revisão antiga é conflito.
 * Uma conta legada passa a ser gerenciada na primeira edição, preservando o alcance anterior como regras pessoais.
 * A conta e o login, compartilhados por todas as fábricas, ficam com [PersonIdentity].
 */
@Service
class PersonAdministrationService(
    private val gate: AdministrationGate,
    private val identity: PersonIdentity,
    private val personPolicies: PersonPolicyRepository,
    private val teams: TeamRepository,
    private val profiles: ProfileRepository,
    private val policies: PolicyRepository,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createPerson(actor: Actor, plant: PlantId, input: PersonInput): AdminPerson {
        val id = input.id ?: UUID.randomUUID()
        val group = gate.lockedGroup(actor, plant)
        val existing = validated(plant, id, input)
        ensure(input.trimmedLogin.isNotEmpty() && input.temporaryPassword != null) {
            "Informe um login e uma senha temporária entre 12 e 128 caracteres"
        }
        if (existing != null) {
            if (existing.replays(input, personPolicies.hasPolicy(plant, id))) return existing
            staleRecord()
        }
        identity.provision(actor, plant, group, id, input)
        return saved(actor, plant, id, input, null, identity.secondFactor(id, false))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updatePerson(actor: Actor, plant: PlantId, id: UUID, input: PersonInput): AdminPerson {
        gate.lockedGroup(actor, plant)
        val prior = validated(plant, id, input) ?: notFound("Pessoa não encontrada")
        requireRevision(prior.revision, input.revision)
        val wasAdministrator = identity.administratorAnywhere(id)
        val directory = identity.change(actor, plant, prior, input)
        personPolicies.savePolicy(plant, id, input.administrator, prior.revision + 1)
        val secondFactor = identity.secondFactor(id, wasAdministrator)
        return saved(actor, plant, id, input, prior) {
            directory()
            secondFactor()
        }
    }

    /** Remove a conta de todas as fábricas e desativa o login; exige ser administrador em todas elas. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deletePerson(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        requireRevision(gate.person(plant, id).revision, revision)
        val directory = identity.remove(actor, id)
        gate.done(actor, AuditAction.ACCOUNT_REMOVE, plant, id)
        directory()
    }

    /** Valida a ficha contra os setores, as equipes e o perfil da fábrica e devolve a pessoa atual, se existir. */
    private fun validated(plant: PlantId, id: UUID, input: PersonInput): AdminPerson? {
        input.validate(gate.sectorIds(plant))
        for (team in input.teamIds) teams.team(plant, team) ?: notFound("Equipe não encontrada")
        input.profileId?.let { profiles.profile(plant, it) ?: notFound("Perfil não encontrado") }
        return if (policies.present(id, plant)) gate.person(plant, id) else null
    }

    /** Grava as mudanças locais e a auditoria antes de editar o diretório, para que uma recusa dele desfaça a transação. */
    private fun saved(
        actor: Actor,
        plant: PlantId,
        id: UUID,
        input: PersonInput,
        prior: AdminPerson?,
        directory: DirectoryChange,
    ): AdminPerson {
        setTeams(plant, id, prior?.teamIds.orEmpty(), input.teamIds)
        personPolicies.replaceRules(plant, id, input.rules)
        personPolicies.setProfile(plant, id, input.profileId)
        gate.logProfile(actor, plant, id, prior?.profileId, input.profileId)
        gate.logRules(actor, plant, id, prior?.rules.orEmpty(), input.rules)
        if (input.administrator != (prior?.administrator ?: false)) {
            gate.log(actor, if (input.administrator) AuditAction.ADMIN_GRANT else AuditAction.ADMIN_REVOKE, plant, id)
        }
        gate.done(actor, if (prior == null) AuditAction.ACCOUNT_CREATE else AuditAction.ACCOUNT_UPDATE, plant, id)
        val person = gate.person(plant, id)
        directory()
        return person
    }

    private fun setTeams(plant: PlantId, id: UUID, before: Set<UUID>, after: Set<UUID>) {
        for (team in before - after) teams.removeMember(plant, team, id)
        for (team in after - before) teams.addMember(plant, team, id)
        for (team in (before - after) + (after - before)) teams.advanceTeam(plant, team)
    }
}
