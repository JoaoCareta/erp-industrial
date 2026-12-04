package erp.access.application

import erp.access.api.AuditedOperation
import erp.access.api.Authorizer
import erp.access.api.Correction
import erp.access.api.CorrectionAudit
import erp.access.api.OperationAudit
import erp.access.api.OperationalAccessDecided
import erp.access.api.Permission
import erp.access.api.PersonScopes
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.GrantPage
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.OperationalGrantDecision
import erp.access.domain.PermissionCatalog
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.access.domain.WorkUnit
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.conflict
import erp.shared.kernel.forbidden
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Registra negativas em transação própria, para que sobrevivam ao rollback do comando negado. */
@Service
class DenialAudit(private val audit: AuditLog) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun record(actor: Actor, action: String, target: String) = audit.denied(actor, action, target, "Sem acesso efetivo")
}

/**
 * Lê a autoridade vigente no banco a cada operação protegida e registra as negativas.
 * A conta precisa estar ativa e pertencer ao grupo dono da fábrica.
 */
@Service
class AuthorizationService(private val policies: PolicyRepository, private val denials: DenialAudit, private val accounts: AccountReader) :
    Authorizer,
    PersonScopes {
    @Suppress("NOTHING_TO_INLINE")
    private inline fun deny(actor: Actor, action: String, target: String): Nothing {
        denials.record(actor, action, target)
        forbidden()
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun deny(actor: Actor, action: Permission, target: String): Nothing = deny(actor, action.key, target)

    @Suppress("NOTHING_TO_INLINE")
    private inline fun denyContext(actor: Actor, plant: PlantId): Nothing = deny(actor, AuditAction.CONTEXT_READ.key, plant.value)

    private fun authority(actor: Actor, plant: PlantId): Authority {
        val account = policies.account(actor) ?: denyContext(actor, plant)
        return policies.load(account, plant) ?: denyContext(actor, plant)
    }

    @Transactional(readOnly = true)
    override fun managed(actor: Actor, plant: PlantId) = authority(actor, plant).managed

    @Transactional(readOnly = true)
    fun requireAdmin(actor: Actor, plant: PlantId): GroupId {
        val person = authority(actor, plant)
        if (!person.administrator) deny(actor, Permission.ADMIN_OPEN, plant.value)
        return person.group
    }

    @Transactional(readOnly = true)
    override fun availableScope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val person = authority(actor, plant)
        if (!policies.present(person.accountId, plant)) denyContext(actor, plant)
        return person.scope(action)
    }

    @Transactional(readOnly = true)
    override fun scope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val grant = authority(actor, plant).scope(action)
        if (!grant.granted) deny(actor, action, plant.value)
        return grant
    }

    @Transactional(readOnly = true)
    override fun unitScope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val grant = scope(actor, action, plant)
        if (!grant.unrestricted) deny(actor, action, plant.value)
        return grant
    }

    @Transactional(readOnly = true)
    override fun requireAdministrator(actor: Actor, plant: PlantId) {
        requireAdmin(actor, plant)
    }

    /** Usado depois de autenticar o administrador; a identidade consultada nunca substitui a de quem chama. */
    @Transactional(readOnly = true)
    override fun scopeOf(plant: PlantId, person: UUID, action: Permission): RecordScope = scopeForPerson(plant, person, action)

    @Transactional(readOnly = true)
    fun scopeForPerson(plant: PlantId, account: UUID, action: Permission): RecordScope {
        if (!policies.present(account, plant)) notFound("Pessoa não encontrada")
        return policies.load(account, plant)?.scope(action) ?: notFound("Pessoa não encontrada")
    }

    /**
     * Rota sem projeção por registro: a conta gerenciada precisa abrir o módulo na fábrica inteira e ver todos os seus campos.
     * Contas legadas e administradores seguem só a ação exigida pela rota.
     */
    @Transactional(readOnly = true)
    fun requireUnprojected(actor: Actor, plant: PlantId, module: String) {
        val person = authority(actor, plant)
        if (!person.managed || person.administrator) return
        val model = PermissionCatalog.modules.find { it.id == module } ?: deny(actor, module, plant.value)
        val grant = person.scope("$module.open")
        if (!grant.unrestricted || !model.fields.all { grant.allowsField(it.key) }) deny(actor, module, plant.value)
    }

    /** Sem setor, a ação precisa valer na fábrica inteira; com setor, naquele setor. */
    @Transactional(readOnly = true)
    override fun require(actor: Actor, action: Permission, plant: PlantId, sector: String?): PlantAccess {
        val person = authority(actor, plant)
        val grant = person.scope(action)
        if (!grant.granted) deny(actor, action, plant.value)
        if (if (sector == null) !grant.unrestricted else !grant.allows(sector)) deny(actor, action, "$plant/${sector.orEmpty()}")
        return PlantAccess(plant, grant.group, actor, policies.accountName(person.accountId))
    }

    /** A ação vale na unidade inteira de cada unidade do grupo; a concessão devolvida é a da unidade da rota. */
    @Transactional(readOnly = true)
    fun requireGroup(actor: Actor, action: Permission, plant: PlantId): PlantAccess {
        val access = require(actor, action, plant, null)
        for (other in accounts.plants(access.group)) if (other != plant) require(actor, action, other, null)
        return access
    }
}
