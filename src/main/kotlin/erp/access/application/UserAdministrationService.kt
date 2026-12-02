package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.DirectoryView
import erp.access.domain.PermissionCatalog
import erp.access.domain.PersonInput
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.access.domain.Sector
import erp.access.domain.SectorInput
import erp.access.domain.TeamInput
import erp.access.domain.requireRevision
import erp.access.domain.ruleChanges
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantChanged
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Administração de pessoas e equipes da fábrica. Cada ficha tem uma revisão; editar com revisão antiga é conflito.
 * Uma conta legada passa a ser gerenciada na primeira edição, preservando o alcance anterior como regras pessoais.
 * Nome, login e senha vivem no provedor de identidade e são compartilhados por todas as fábricas da conta: mudá-los
 * exige ser administrador em todas elas.
 */
@Service
class UserAdministrationService(
    private val repository: AdministrationRepository,
    private val policies: PolicyRepository,
    private val authorization: AuthorizationService,
    private val identity: DirectoryIdentity,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    private fun lockedGroup(actor: Actor, plant: PlantId): GroupId {
        val group = repository.lockGroup(plant) ?: notFound("Unidade não encontrada")
        authorization.requireAdmin(actor, plant)
        events.publishEvent(PlantChanged(plant))
        return group
    }

    private fun team(plant: PlantId, id: UUID): AdminTeam = repository.team(plant, id) ?: notFound("Equipe não encontrada")

    private fun profile(plant: PlantId, id: UUID): AdminProfile = repository.profile(plant, id) ?: notFound("Perfil não encontrado")

    /** Uma fábrica ainda legada compartilha a maior revisão conhecida da conta até a primeira política local ser gravada. */
    private fun person(plant: PlantId, id: UUID, sectors: List<Sector>? = null): AdminPerson {
        if (!policies.present(id, plant)) notFound("Pessoa não encontrada")
        val policy = policies.load(id, plant, sectors) ?: notFound("Pessoa não encontrada")
        val record = repository.person(plant, id) ?: notFound("Pessoa não encontrada")
        return AdminPerson(
            id,
            record.name,
            record.login,
            policy.administrator,
            record.revision,
            repository.personTeams(plant, id),
            policy.editableRules(),
            policy.summary(),
            repository.personProfile(plant, id),
        )
    }

    private fun sectorIds(plant: PlantId) = policies.sectors(plant).map { it.id }.toSet()

    private fun ensureAdminEverywhere(actor: Actor, id: UUID) = policies.plantsOf(id).forEach { authorization.requireAdmin(actor, it) }

    private fun checkLogin(issuer: String, login: String, id: UUID) {
        if (repository.loginTaken(issuer, login, id)) conflict("Login já cadastrado")
    }

    private fun log(actor: Actor, action: String, plant: PlantId, id: UUID) =
        audit.record(actor.subject, action, "$plant/$id", "allowed", "Administração do ERP")

    private fun logRules(actor: Actor, plant: PlantId, id: UUID, before: List<PersonRule>, after: List<PersonRule>) {
        for ((scope, change) in ruleChanges(
            before,
            after,
        )) {
            audit.record(actor.subject, "access.rule", "$plant/$id/$scope", "allowed", change)
        }
    }

    private fun setTeams(plant: PlantId, id: UUID, before: Set<UUID>, after: Set<UUID>) {
        for (team in before - after) repository.removeMember(plant, team, id)
        for (team in after - before) repository.addMember(plant, team, id)
        for (team in (before - after) + (after - before)) repository.advanceTeam(plant, team)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun view(actor: Actor, plant: PlantId): DirectoryView {
        val group = authorization.requireAdmin(actor, plant)
        val sectors = policies.sectors(plant)
        val people = repository.people(group, plant).map { person(plant, it, sectors) }
        val teams = repository.teams(plant).map { team(plant, it) }
        return DirectoryView(PermissionCatalog.capabilities, people, teams, sectors, PermissionCatalog.modules, repository.profiles(plant))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createPerson(actor: Actor, plant: PlantId, input: PersonInput): AdminPerson =
        savePerson(actor, plant, input.id ?: UUID.randomUUID(), input, true)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updatePerson(actor: Actor, plant: PlantId, id: UUID, input: PersonInput): AdminPerson = savePerson(actor, plant, id, input, false)

    /** Grava as mudanças locais e a auditoria antes de editar o diretório, para que uma recusa dele desfaça a transação. */
    private fun savePerson(actor: Actor, plant: PlantId, id: UUID, input: PersonInput, create: Boolean): AdminPerson {
        val group = lockedGroup(actor, plant)
        input.validate(sectorIds(plant))
        val name = input.trimmedName
        val login = input.trimmedLogin
        val password = input.temporaryPassword
        for (team in input.teamIds) team(plant, team)
        input.profileId?.let { profile(plant, it) }
        val existing = if (policies.present(id, plant)) person(plant, id) else null
        var updateDirectory: (() -> Unit)? = null
        if (create) {
            ensure(login.isNotEmpty() && password != null) { "Informe um login e uma senha temporária entre 12 e 128 caracteres" }
            if (existing != null) {
                if (existing.replays(input, repository.hasPolicy(plant, id))) return existing
                staleRecord()
            }
            if (repository.accountExists(id)) staleRecord()
            checkLogin(actor.issuer, login, id)
            val subject = identity.provision(actor.issuer, id, login, name, password!!)
            repository.createAccount(id, group, Actor(actor.issuer, subject), name, login)
            repository.createPolicy(plant, id, input.administrator)
        } else {
            val prior = existing ?: notFound("Pessoa não encontrada")
            requireRevision(prior.revision, input.revision)
            val editedLogin = if (input.login == null) prior.login else login
            ensure(editedLogin.isNotEmpty() || prior.login.isEmpty()) { "Informe o login do usuário" }
            val newLogin = editedLogin.takeIf { it != prior.login }
            val newName = name.takeIf { it != prior.name }
            if (newLogin != null || newName != null || password != null) {
                ensureAdminEverywhere(actor, id)
                val bound = repository.identity(id)
                if (newLogin != null) checkLogin(bound.issuer, newLogin, id)
                if (newName != null || newLogin != null) repository.renameAccount(id, name, editedLogin.ifEmpty { null })
                repository.advanceOtherPolicies(id, plant)
                if (password != null) log(actor, "account.password.reset", plant, id)
                updateDirectory = { identity.update(bound.issuer, bound.subject, newLogin, newName, password) }
            }
            repository.savePolicy(plant, id, input.administrator, prior.revision + 1)
        }
        setTeams(plant, id, existing?.teamIds.orEmpty(), input.teamIds)
        repository.replaceRules(plant, id, input.rules)
        repository.setProfile(plant, id, input.profileId)
        if (input.profileId != existing?.profileId) {
            val change = "${existing?.profileId ?: "-"} → ${input.profileId ?: "-"}"
            audit.record(actor.subject, "access.profile", "$plant/$id", "allowed", change)
        }
        logRules(actor, plant, id, existing?.rules.orEmpty(), input.rules)
        log(actor, if (create) "account.create" else "account.update", plant, id)
        if (input.administrator != (existing?.administrator ?: false)) {
            log(actor, if (input.administrator) "admin.grant" else "admin.revoke", plant, id)
        }
        val saved = person(plant, id)
        updateDirectory?.invoke()
        return saved
    }

    /** Remove a conta de todas as fábricas e desativa o login; exige ser administrador em todas elas. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deletePerson(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        lockedGroup(actor, plant)
        requireRevision(person(plant, id).revision, revision)
        ensureAdminEverywhere(actor, id)
        val bound = repository.identity(id)
        repository.removeAccount(id)
        log(actor, "account.remove", plant, id)
        identity.disable(bound.issuer, bound.subject)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createTeam(actor: Actor, plant: PlantId, input: TeamInput): AdminTeam =
        saveTeam(actor, plant, input.id ?: UUID.randomUUID(), input, true)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateTeam(actor: Actor, plant: PlantId, id: UUID, input: TeamInput): AdminTeam = saveTeam(actor, plant, id, input, false)

    private fun saveTeam(actor: Actor, plant: PlantId, id: UUID, input: TeamInput, create: Boolean): AdminTeam {
        lockedGroup(actor, plant)
        input.validate(sectorIds(plant))
        val name = input.trimmedName
        val existing = repository.team(plant, id)
        if (create && existing != null) {
            if (existing.replays(input)) return existing
            staleRecord()
        }
        val members = input.memberIds.associateWith { person(plant, it) }
        if (create) {
            repository.createTeam(plant, id, input.sectorId, name)
        } else {
            requireRevision(existing?.revision ?: notFound("Equipe não encontrada"), input.revision)
            repository.updateTeam(plant, id, input.sectorId, name)
        }
        repository.replaceRights(id, input.rights)
        val before = existing?.memberIds.orEmpty()
        for (account in before - input.memberIds) repository.removeMember(plant, id, account)
        for (account in input.memberIds - before) {
            // A primeira equipe torna a conta gerenciada, preservando revisão, perfil e regras legadas.
            if (!repository.hasPolicy(plant, account)) {
                val legacy = members.getValue(account)
                repository.createPolicy(plant, account, legacy.administrator, legacy.revision)
                repository.replaceRules(plant, account, legacy.rules)
            }
            repository.addMember(plant, id, account)
        }
        for (account in (before - input.memberIds) + (input.memberIds - before)) repository.advancePolicy(plant, account)
        logRules(actor, plant, id, existing?.asRules().orEmpty(), input.rights.map { PersonRule(it, input.sectorId, "allow") })
        log(actor, if (create) "team.create" else "team.update", plant, id)
        return team(plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteTeam(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        lockedGroup(actor, plant)
        requireRevision(team(plant, id).revision, revision)
        repository.removeTeam(plant, id)
        log(actor, "team.remove", plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createProfile(actor: Actor, plant: PlantId, input: ProfileInput): AdminProfile =
        saveProfile(actor, plant, input.id ?: UUID.randomUUID(), input, true)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateProfile(actor: Actor, plant: PlantId, id: UUID, input: ProfileInput): AdminProfile =
        saveProfile(actor, plant, id, input, false)

    private fun saveProfile(actor: Actor, plant: PlantId, id: UUID, input: ProfileInput, create: Boolean): AdminProfile {
        lockedGroup(actor, plant)
        input.validate()
        val existing = repository.profile(plant, id)
        if (create && existing != null) {
            if (existing.replays(input)) return existing
            staleRecord()
        }
        if (!create) requireRevision(existing?.revision ?: notFound("Perfil não encontrado"), input.revision)
        if (repository.profiles(plant).any { it.id != id && it.name.equals(input.trimmedName, ignoreCase = true) }) {
            conflict("Já existe um perfil com esse nome")
        }
        if (create) repository.createProfile(plant, input, id) else repository.updateProfile(plant, input, id)
        val rights = { keys: Set<String> -> keys.map { PersonRule(it, null, "allow") } }
        logRules(actor, plant, id, rights(existing?.rights.orEmpty()), rights(input.rights))
        log(actor, if (create) "profile.create" else "profile.update", plant, id)
        return profile(plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteProfile(actor: Actor, plant: PlantId, id: UUID, revision: Int) {
        lockedGroup(actor, plant)
        requireRevision(profile(plant, id).revision, revision)
        repository.removeProfile(plant, id)
        log(actor, "profile.remove", plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createSector(actor: Actor, plant: PlantId, input: SectorInput): Sector {
        lockedGroup(actor, plant)
        input.validate()
        val sectors = policies.sectors(plant)
        sectors.find { it.id == input.id && it.name == input.trimmedName }?.let { return it }
        ensureNoConflict(sectors.none { it.id == input.id || it.name.equals(input.trimmedName, ignoreCase = true) }) {
            "Já existe um setor com esse nome"
        }
        repository.createSector(plant, input.id, input.trimmedName)
        audit.record(actor.subject, "sector.create", "$plant/${input.id}", "allowed", input.trimmedName)
        return Sector(input.id, input.trimmedName)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteSector(actor: Actor, plant: PlantId, id: String) {
        lockedGroup(actor, plant)
        if (id !in sectorIds(plant)) throw DomainError.NotFound("Setor não encontrado")
        ensureNoConflict(!repository.sectorInUse(plant, id)) { "Setor em uso por equipes ou regras pessoais" }
        repository.removeSector(plant, id)
        audit.record(actor.subject, "sector.remove", "$plant/$id", "allowed", "Administração do ERP")
    }
}
