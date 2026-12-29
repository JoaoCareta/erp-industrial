package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AuditAction
import erp.access.domain.MembershipChange
import erp.access.domain.PersonInput
import erp.access.domain.inheritedRight
import erp.access.domain.personChanges
import erp.access.domain.personId
import erp.access.domain.replayedCreation
import erp.access.domain.requireRevision
import erp.access.domain.requireRoleKept
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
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
        val group = gate.lockedGroup(actor, plant)
        val id = personId(group, input.id ?: UUID.randomUUID())
        val existing = validated(plant, id, input)
        input.requireCredentials()
        replayedCreation(existing, existing != null) { it.replays(input, personPolicies.hasPolicy(plant, id)) }?.let { return it }
        identity.provision(actor, plant, group, id, input)
        return saved(actor, plant, id, input, null, noDirectoryChange)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updatePerson(actor: Actor, plant: PlantId, id: UUID, input: PersonInput): AdminPerson {
        gate.lockedGroup(actor, plant)
        val prior = validated(plant, id, input) ?: notFound("Pessoa não encontrada")
        requireRevision(prior.revision, input.revision)
        prior.requireRoleKept(input, { identity.owns(actor, id) }) { policies.administrators(listOf(plant)) }
        val directory = identity.change(actor, plant, prior, input)
        personPolicies.savePolicy(plant, id, input.administrator, prior.revision + 1)
        return saved(actor, plant, id, input, prior, directory)
    }

    /** Remove a conta de todas as fábricas e desativa o login; exige ser administrador em todas elas, e cada uma mantém outro. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deletePerson(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        requireRevision(gate.person(plant, id).revision, revision)
        val disableLogin = identity.remove(actor, id)
        gate.done(actor, AuditAction.ACCOUNT_REMOVE, plant, id)
        disableLogin.invoke()
    }

    /**
     * Valida a ficha contra os setores, as equipes e o perfil da fábrica e devolve a pessoa atual, se existir; as regras vêm
     * com o que exigem, sobre o que o perfil e as equipes já dão (terceiro dia, T1-01).
     */
    private fun validated(plant: PlantId, id: UUID, input: PersonInput): AdminPerson? {
        input.validate(gate.sectorIds(plant))
        val all = teams.teams(plant)
        if (!all.map { it.id }.containsAll(input.teamIds)) notFound("Equipe não encontrada")
        val profile = input.profileId?.let { requireProfile(plant, it) }
        val existing = existing(plant, id)
        input.validateRequirements(existing?.rules.orEmpty(), inheritedRight(profile, all.filter { it.id in input.teamIds }))
        return existing
    }

    private fun requireProfile(plant: PlantId, profile: UUID) = profiles.profile(plant, profile) ?: notFound("Perfil não encontrado")

    /** A pessoa atual da fábrica, ou nula quando ela ainda não está nesta fábrica. */
    private fun existing(plant: PlantId, id: UUID): AdminPerson? = if (policies.present(id, plant)) gate.person(plant, id) else null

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
        gate.logAdministrator(actor, plant, id, prior?.administrator == true, input.administrator)
        val action = if (prior == null) AuditAction.ACCOUNT_CREATE else AuditAction.ACCOUNT_UPDATE
        gate.done(actor, action, plant, id, prior?.let { personChanges(it, input) }.orEmpty())
        val person = gate.person(plant, id)
        directory()
        return person
    }

    private fun setTeams(plant: PlantId, id: UUID, before: Set<UUID>, after: Set<UUID>) {
        val change = MembershipChange.between(before, after)
        for (team in change.removed) teams.removeMember(plant, team, id)
        for (team in change.added) teams.addMember(plant, team, id)
        advanceTeams(plant, change.changed)
    }

    /** Cada equipe que ganhou ou perdeu a pessoa avança a revisão. */
    private fun advanceTeams(plant: PlantId, changed: Set<UUID>) {
        for (team in changed) teams.advanceTeam(plant, team)
    }
}
