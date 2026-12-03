package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AuditAction
import erp.access.domain.PersonInput
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import org.springframework.stereotype.Component
import java.util.UUID

/** Mudança no provedor de identidade, aplicada só depois que as mudanças locais e a auditoria foram gravadas. */
typealias DirectoryChange = () -> Unit

val noDirectoryChange: DirectoryChange = {}

/**
 * Conta e login de uma pessoa. Nome, login e senha vivem no provedor de identidade e são compartilhados por todas as
 * fábricas da conta: mudá-los, ou remover a conta, exige ser administrador em todas elas.
 */
@Component
class PersonIdentity(
    private val gate: AdministrationGate,
    private val accounts: AccountRepository,
    private val personPolicies: PersonPolicyRepository,
    private val policies: PolicyRepository,
    private val authorization: AuthorizationService,
    private val identity: DirectoryIdentity,
) {
    fun provision(actor: Actor, plant: PlantId, group: GroupId, id: UUID, input: PersonInput) {
        if (accounts.accountExists(id)) staleRecord()
        checkLogin(actor.issuer, input.trimmedLogin, id)
        val password = checkNotNull(input.temporaryPassword)
        val email = input.trimmedEmail?.ifEmpty { null }
        val subject = identity.provision(actor.issuer, id, input.trimmedLogin, input.trimmedName, password, email)
        accounts.createAccount(id, group, Actor(actor.issuer, subject), input.trimmedName, input.trimmedLogin, email)
        personPolicies.createPolicy(plant, id, input.administrator)
    }

    /** A mudança de nome, login, e-mail ou senha avança a revisão da pessoa nas outras fábricas. */
    fun change(actor: Actor, plant: PlantId, prior: AdminPerson, input: PersonInput): DirectoryChange {
        val id = prior.id
        val password = input.temporaryPassword
        val editedLogin = if (input.login == null) prior.login else input.trimmedLogin
        ensure(editedLogin.isNotEmpty() || prior.login.isEmpty()) { "Informe o login do usuário" }
        val newLogin = editedLogin.takeIf { it != prior.login }
        val newName = input.trimmedName.takeIf { it != prior.name }
        val newEmail = input.trimmedEmail?.takeIf { it != prior.email }
        val renamed = newLogin != null || newName != null || newEmail != null
        if (!renamed && password == null) return noDirectoryChange
        ensureAdminEverywhere(actor, id)
        if (password != null) ensureNotAnotherAdministrator(actor, id)
        val bound = accounts.identity(id)
        if (newLogin != null) checkLogin(bound.issuer, newLogin, id)
        if (renamed) accounts.renameAccount(id, input.trimmedName, editedLogin.ifEmpty { null }, (newEmail ?: prior.email).ifEmpty { null })
        personPolicies.advanceOtherPolicies(id, plant)
        if (password != null) gate.log(actor, AuditAction.ACCOUNT_PASSWORD_RESET, plant, id)
        return { identity.update(bound.issuer, bound.subject, newLogin, newName, password, newEmail) }
    }

    /** Administrador em qualquer fábrica entra com segundo fator: o diretório recebe o papel quando isso muda. */
    fun secondFactor(id: UUID, wasAdministrator: Boolean): DirectoryChange {
        val administrator = administratorAnywhere(id)
        if (administrator == wasAdministrator) return noDirectoryChange
        val bound = accounts.identity(id)
        return { identity.administrator(bound.issuer, bound.subject, administrator) }
    }

    fun administratorAnywhere(id: UUID) = policies.plantsOf(id).any { policies.load(id, it)?.administrator == true }

    /** Remove a conta de todas as fábricas; a mudança devolvida desativa o login. */
    fun remove(actor: Actor, id: UUID): DirectoryChange {
        ensureAdminEverywhere(actor, id)
        val bound = accounts.identity(id)
        accounts.removeAccount(id)
        return { identity.disable(bound.issuer, bound.subject) }
    }

    /**
     * Quem define a senha temporária entra como o dono da conta. Entre administradores isso seria tomar a conta do outro,
     * então só o próprio titular troca a senha de um administrador. Vale para quem é administrador em qualquer fábrica,
     * mesmo que a ficha enviada tire o papel: a ficha gravada ainda o tem.
     */
    private fun ensureNotAnotherAdministrator(actor: Actor, id: UUID) {
        if (policies.account(actor) != id && administratorAnywhere(id)) {
            conflict("Um administrador não redefine a senha de outro administrador")
        }
    }

    private fun ensureAdminEverywhere(actor: Actor, id: UUID) = policies.plantsOf(id).forEach { authorization.requireAdmin(actor, it) }

    private fun checkLogin(issuer: String, login: String, id: UUID) {
        if (accounts.loginTaken(issuer, login, id)) conflict("Login já cadastrado")
    }
}
