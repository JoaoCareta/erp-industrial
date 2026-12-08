package erp.access.application

import erp.access.api.AuditedOperation
import erp.access.api.Authorizer
import erp.access.api.Correction
import erp.access.api.CorrectionAudit
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PersonScopes
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.access.api.RequiresAction
import erp.access.api.UnitModule
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.access.domain.WorkUnit
import erp.access.domain.wholeRecordsDenial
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

/**
 * As ações de [RequiresAction], exigidas antes do handler na ordem declarada; vale a última concessão. Com
 * [RequiresAction.group], cada ação vale em todas as unidades do grupo; com [RequiresAction.sector], no setor da rota.
 */
@Service
class RouteAccess(private val authorization: AuthorizationService) {
    fun require(actor: Actor, plant: PlantId, route: RequiresAction, sector: String?): PlantAccess {
        val within = if (route.sector) checkNotNull(sector) { "Rota sem o setor" } else null
        val group = route.group
        return route.actions.map {
            if (group) authorization.requireGroup(actor, it, plant) else authorization.require(actor, it, plant, within)
        }.last()
    }
}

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
    private fun account(actor: Actor, plant: PlantId): UUID = policies.account(actor) ?: denials.denyContext(actor, plant)

    private fun authority(actor: Actor, plant: PlantId): Authority =
        policies.load(account(actor, plant), plant) ?: denials.denyContext(actor, plant)

    /**
     * A autoridade de [actor] em cada uma das [plants], lida de uma vez e entregue na ordem delas: a sequência nega o
     * contexto da fábrica de que ele não participa quando chega nela, como a leitura de uma fábrica por vez negava.
     */
    private fun authorities(actor: Actor, plants: Collection<PlantId>): Sequence<Pair<PlantId, Authority>> {
        val found = plants.firstOrNull()?.let { policies.authorities(account(actor, it), plants) }.orEmpty()
        return plants.asSequence().map { it to found.getOrElse(it) { denials.denyContext(actor, it) } }
    }

    @Transactional(readOnly = true)
    override fun managed(actor: Actor, plant: PlantId) = authority(actor, plant).managed

    @Transactional(readOnly = true)
    fun requireAdmin(actor: Actor, plant: PlantId): GroupId {
        val person = authority(actor, plant)
        if (!person.administrator) denials.deny(actor, Permission.ADMIN_OPEN, plant.value)
        return person.group
    }

    /** Exige que [actor] administre cada uma das [plants]. */
    @Transactional(readOnly = true)
    fun requireAdmin(actor: Actor, plants: Collection<PlantId>) {
        for ((plant, person) in authorities(
            actor,
            plants,
        )) {
            if (!person.administrator) denials.deny(actor, Permission.ADMIN_OPEN, plant.value)
        }
    }

    @Transactional(readOnly = true)
    override fun availableScope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val person = authority(actor, plant)
        if (!policies.present(person.accountId, plant)) denials.denyContext(actor, plant)
        return person.scope(action)
    }

    @Transactional(readOnly = true)
    override fun scope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val grant = authority(actor, plant).scope(action)
        if (!grant.granted) denials.deny(actor, action, plant.value)
        return grant
    }

    @Transactional(readOnly = true)
    override fun unitScope(actor: Actor, action: Permission, plant: PlantId): RecordScope {
        val grant = scope(actor, action, plant)
        if (!grant.unrestricted) denials.deny(actor, action, plant.value)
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

    /** Rota de unidade sem projeção por registro, do [module] declarado no controller: ver [wholeRecordsDenial]. */
    @Transactional(readOnly = true)
    fun requireWholeRecords(actor: Actor, plant: PlantId, module: UnitModule?) {
        val denied = authority(actor, plant).wholeRecordsDenial(module) ?: return
        denials.deny(actor, denied, plant.value)
    }

    /** Sem setor, a ação precisa valer na fábrica inteira; com setor, naquele setor. */
    @Transactional(readOnly = true)
    override fun require(actor: Actor, action: Permission, plant: PlantId, sector: String?): PlantAccess {
        val person = authority(actor, plant)
        val grant = person.scope(action)
        if (!grant.granted) denials.deny(actor, action, plant.value)
        if (!grant.reaches(sector)) denials.deny(actor, action, "$plant/${sector.orEmpty()}")
        return PlantAccess(plant, grant.group, actor, policies.accountName(person.accountId))
    }

    /** A ação vale na unidade inteira de cada unidade do grupo; a concessão devolvida é a da unidade da rota. */
    @Transactional(readOnly = true)
    fun requireGroup(actor: Actor, action: Permission, plant: PlantId): PlantAccess {
        val access = require(actor, action, plant, null)
        for ((other, person) in authorities(
            actor,
            accounts.plants(access.group) - plant,
        )) {
            denials.requireWhole(actor, action, other, person.scope(action))
        }
        return access
    }
}

@Suppress("NOTHING_TO_INLINE")
private inline fun DenialAudit.deny(actor: Actor, action: String, target: String): Nothing {
    record(actor, action, target)
    forbidden()
}

@Suppress("NOTHING_TO_INLINE")
private inline fun DenialAudit.deny(actor: Actor, action: Permission, target: String): Nothing = deny(actor, action.key, target)

@Suppress("NOTHING_TO_INLINE")
private inline fun DenialAudit.denyContext(actor: Actor, plant: PlantId): Nothing = deny(actor, AuditAction.CONTEXT_READ.key, plant.value)

/** Como [AuthorizationService.require] sem setor, com a autoridade já lida: as negativas têm os mesmos alvos. */
private fun DenialAudit.requireWhole(actor: Actor, action: Permission, plant: PlantId, grant: RecordScope) {
    if (!grant.granted) deny(actor, action, plant.value)
    if (!grant.unrestricted) deny(actor, action, "$plant/")
}
