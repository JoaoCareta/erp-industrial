package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.DirectoryView
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonInput
import erp.access.domain.requireRevision
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Mudança no provedor de identidade, aplicada só depois que as mudanças locais e a auditoria foram gravadas. */
private typealias DirectoryChange = () -> Unit

private val noDirectoryChange: DirectoryChange = {}

/**
 * Administração de pessoas da fábrica. Cada ficha tem uma revisão; editar com revisão antiga é conflito.
 * Uma conta legada passa a ser gerenciada na primeira edição, preservando o alcance anterior como regras pessoais.
 * Nome, login e senha vivem no provedor de identidade e são compartilhados por todas as fábricas da conta: mudá-los
 * exige ser administrador em todas elas.
 */
@Service
class PersonAdministrationService(
    private val gate: AdministrationGate,
    private val accounts: AccountRepository,
    private val personPolicies: PersonPolicyRepository,
    private val teams: TeamRepository,
    private val profiles: ProfileRepository,
    private val policies: PolicyRepository,
    private val authorization: AuthorizationService,
    private val identity: DirectoryIdentity,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun view(actor: Actor, plant: PlantId): DirectoryView {
        val group = authorization.requireAdmin(actor, plant)
        val sectors = policies.sectors(plant)
        val people = accounts.people(group, plant).map { gate.person(plant, it, sectors) }
        val listed = teams.teams(plant).map { teams.team(plant, it) ?: notFound("Equipe não encontrada") }
        return DirectoryView(PermissionCatalog.capabilities, people, listed, sectors, PermissionCatalog.modules, profiles.profiles(plant))
    }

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
        provision(actor, plant, group, id, input)
        return saved(actor, plant, id, input, null, noDirectoryChange)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updatePerson(actor: Actor, plant: PlantId, id: UUID, input: PersonInput): AdminPerson {
        gate.lockedGroup(actor, plant)
        val prior = validated(plant, id, input) ?: notFound("Pessoa não encontrada")
        requireRevision(prior.revision, input.revision)
        val directory = changeIdentity(actor, plant, prior, input)
        personPolicies.savePolicy(plant, id, input.administrator, prior.revision + 1)
        return saved(actor, plant, id, input, prior, directory)
    }

    /** Remove a conta de todas as fábricas e desativa o login; exige ser administrador em todas elas. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deletePerson(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        gate.lockedGroup(actor, plant)
        requireRevision(gate.person(plant, id).revision, revision)
        ensureAdminEverywhere(actor, id)
        val bound = accounts.identity(id)
        accounts.removeAccount(id)
        gate.log(actor, "account.remove", plant, id)
        identity.disable(bound.issuer, bound.subject)
    }

    /** Valida a ficha contra os setores, as equipes e o perfil da fábrica e devolve a pessoa atual, se existir. */
    private fun validated(plant: PlantId, id: UUID, input: PersonInput): AdminPerson? {
        input.validate(gate.sectorIds(plant))
        for (team in input.teamIds) teams.team(plant, team) ?: notFound("Equipe não encontrada")
        input.profileId?.let { profiles.profile(plant, it) ?: notFound("Perfil não encontrado") }
        return if (policies.present(id, plant)) gate.person(plant, id) else null
    }

    private fun provision(actor: Actor, plant: PlantId, group: GroupId, id: UUID, input: PersonInput) {
        if (accounts.accountExists(id)) staleRecord()
        checkLogin(actor.issuer, input.trimmedLogin, id)
        val password = checkNotNull(input.temporaryPassword)
        val subject = identity.provision(actor.issuer, id, input.trimmedLogin, input.trimmedName, password)
        accounts.createAccount(id, group, Actor(actor.issuer, subject), input.trimmedName, input.trimmedLogin)
        personPolicies.createPolicy(plant, id, input.administrator)
    }

    /** Nome, login e senha valem em todas as fábricas da conta; a mudança avança a revisão das outras fábricas. */
    private fun changeIdentity(actor: Actor, plant: PlantId, prior: AdminPerson, input: PersonInput): DirectoryChange {
        val id = prior.id
        val password = input.temporaryPassword
        val editedLogin = if (input.login == null) prior.login else input.trimmedLogin
        ensure(editedLogin.isNotEmpty() || prior.login.isEmpty()) { "Informe o login do usuário" }
        val newLogin = editedLogin.takeIf { it != prior.login }
        val newName = input.trimmedName.takeIf { it != prior.name }
        val renamed = newLogin != null || newName != null
        if (!renamed && password == null) return noDirectoryChange
        ensureAdminEverywhere(actor, id)
        val bound = accounts.identity(id)
        if (newLogin != null) checkLogin(bound.issuer, newLogin, id)
        if (renamed) accounts.renameAccount(id, input.trimmedName, editedLogin.ifEmpty { null })
        personPolicies.advanceOtherPolicies(id, plant)
        if (password != null) gate.log(actor, "account.password.reset", plant, id)
        return { identity.update(bound.issuer, bound.subject, newLogin, newName, password) }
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
        gate.log(actor, if (prior == null) "account.create" else "account.update", plant, id)
        if (input.administrator != (prior?.administrator ?: false)) {
            gate.log(actor, if (input.administrator) "admin.grant" else "admin.revoke", plant, id)
        }
        val person = gate.person(plant, id)
        directory()
        return person
    }

    private fun setTeams(plant: PlantId, id: UUID, before: Set<UUID>, after: Set<UUID>) {
        for (team in before - after) teams.removeMember(plant, team, id)
        for (team in after - before) teams.addMember(plant, team, id)
        for (team in (before - after) + (after - before)) teams.advanceTeam(plant, team)
    }

    private fun ensureAdminEverywhere(actor: Actor, id: UUID) = policies.plantsOf(id).forEach { authorization.requireAdmin(actor, it) }

    private fun checkLogin(issuer: String, login: String, id: UUID) {
        if (accounts.loginTaken(issuer, login, id)) conflict("Login já cadastrado")
    }
}
