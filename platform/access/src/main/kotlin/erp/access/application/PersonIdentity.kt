package erp.access.application

import erp.access.domain.AdminPerson
import erp.access.domain.AuditAction
import erp.access.domain.IdentityChange
import erp.access.domain.PersonInput
import erp.access.domain.requireAnotherAdministrator
import erp.access.domain.requireFreeLogin
import erp.access.domain.staleRecord
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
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
        requireFreeLogin(accounts.loginTaken(actor.issuer, input.trimmedLogin, id))
        val password = checkNotNull(input.temporaryPassword)
        val email = input.trimmedEmail?.ifEmpty { null }
        val subject = identity.provision(actor.issuer, id, input.trimmedLogin, input.trimmedName, password, email)
        accounts.createAccount(id, group, Actor(actor.issuer, subject), input.trimmedName, input.trimmedLogin, email)
        personPolicies.createPolicy(plant, id, input.administrator)
    }

    /** A mudança de nome, login, e-mail ou senha avança a revisão da pessoa nas outras fábricas. */
    fun change(actor: Actor, plant: PlantId, prior: AdminPerson, input: PersonInput): DirectoryChange {
        val id = prior.id
        val change = IdentityChange(prior, input)
        if (change.none) return noDirectoryChange
        administered(actor, id)
        change.requireOwnCredentials({ owns(actor, id) }) { administratorAnywhere(id) }
        val bound = accounts.identity(id)
        rename(bound.issuer, id, change)
        personPolicies.advanceOtherPolicies(id, plant)
        change.password?.let { gate.log(actor, AuditAction.ACCOUNT_PASSWORD_RESET, plant, id) }
        return { identity.update(bound.issuer, bound.subject, change.newLogin, change.newName, change.password, change.newEmail) }
    }

    /** Se a conta de quem chama é a da própria pessoa. */
    fun owns(actor: Actor, id: UUID) = policies.account(actor) == id

    fun administratorAnywhere(id: UUID) = policies.authorities(id, policies.plantsOf(id)).values.any { it.administrator }

    /** Remove a conta de todas as fábricas, se cada uma mantém outro administrador; a mudança devolvida desativa o login. */
    fun remove(actor: Actor, id: UUID): DirectoryChange {
        requireAnotherAdministrator(id, policies.administrators(administered(actor, id)))
        val bound = accounts.identity(id)
        accounts.removeAccount(id)
        return { identity.disable(bound.issuer, bound.subject) }
    }

    private fun rename(issuer: String, id: UUID, change: IdentityChange) {
        change.newLogin?.let { requireFreeLogin(accounts.loginTaken(issuer, it, id)) }
        if (change.renamed) accounts.renameAccount(id, change.name, change.storedLogin, change.storedEmail)
    }

    /** As fábricas da pessoa, quando quem chama administra todas; senão, a negativa. */
    private fun administered(actor: Actor, id: UUID) = policies.plantsOf(id).also { authorization.requireAdmin(actor, it) }
}
