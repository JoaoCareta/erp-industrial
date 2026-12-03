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
import org.springframework.context.ApplicationEventPublisher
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
    private fun deny(actor: Actor, action: String, target: String): Nothing {
        denials.record(actor, action, target)
        forbidden()
    }

    private fun deny(actor: Actor, action: Permission, target: String): Nothing = deny(actor, action.key, target)

    private fun denyContext(actor: Actor, plant: PlantId): Nothing = deny(actor, AuditAction.CONTEXT_READ.key, plant.value)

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

/** Unidades, ações e setores da conta autenticada, usados para montar a estação de trabalho. */
@Service
class WorkContextQuery(private val policies: PolicyRepository, private val accounts: AccountReader, private val denials: DenialAudit) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun context(actor: Actor): WorkContext {
        val account = policies.account(actor)
        if (account == null) {
            denials.record(actor, AuditAction.CONTEXT_READ.key, "login")
            forbidden()
        }
        val units = accounts.units(account).map { unit ->
            val plant = PlantId(unit.id)
            val person = checkNotNull(policies.load(account, plant)) { "Conta fora do grupo da fábrica $plant" }
            val actions = if (person.managed) {
                person.advertised()
            } else {
                accounts.legacyActions(account, plant) +
                    if (person.administrator) listOf(OPERATIONS_ADMINISTRATION, Permission.ADMIN_OPEN.key) else emptyList()
            }
            val team = person.scope(Permission.TEAM_OPEN)
            person.group to WorkUnit(
                unit.id,
                unit.name,
                unit.groupName,
                actions,
                person.sectors.filter { team.allows(it.id) },
                unit.timeZone,
                person.managed,
                person.revision(plant, policies.memberships(plant, person)),
            )
        }
        return WorkContext(account, groupWideOnlyEverywhere(units))
    }

    /** Catálogo e fichas valem para o grupo: a tela só oferece editar e publicar a quem pode em todas as unidades dele. */
    private fun groupWideOnlyEverywhere(units: List<Pair<GroupId, WorkUnit>>): List<WorkUnit> {
        val byGroup = units.groupBy({ it.first }, { it.second })
        return units.map { (group, unit) ->
            val peers = byGroup.getValue(group).associateBy { it.id }
            val plants = accounts.plants(group).map { it.value }
            unit.copy(
                actions = unit.actions.filter { action ->
                    action !in GROUP_WIDE_ACTIONS || plants.all { peers[it]?.actions?.contains(action) == true }
                },
            )
        }
    }
}

private val GROUP_WIDE_ACTIONS = setOf(Permission.ENGINEERING_EDIT.key, Permission.ENGINEERING_PUBLISH.key)

/** Integrantes do setor. Os nomes são um campo protegido (`team.data.people`) do mesmo setor. */
@Service
class TeamQuery(private val accounts: AccountReader, private val authorizer: Authorizer) {
    @Transactional(readOnly = true)
    fun team(actor: Actor, plant: PlantId, sector: String): List<TeamMember> {
        if (!authorizer.scope(actor, Permission.TEAM_OPEN, plant).allowsField(Permission.TEAM_PEOPLE, sector)) return emptyList()
        return accounts.team(plant, sector)
    }
}

/**
 * Concede ou revoga ações operacionais de contas legadas, com motivo, chave de reenvio e trilha de auditoria.
 * Só o administrador da fábrica decide; contas gerenciadas usam a administração de usuários.
 */
@Service
class OperationalGrants(
    private val repository: OperationalGrantRepository,
    private val authorizer: AuthorizationService,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(readOnly = true)
    fun page(actor: Actor, plant: PlantId): GrantPage {
        authorizer.requireAdmin(actor, plant)
        return repository.page(plant)
    }

    /** O bloqueio da fábrica serializa as decisões e a verificação da chave de reenvio. */
    @Transactional
    fun decide(actor: Actor, plant: PlantId, account: UUID, action: String, requestId: UUID, enabled: Boolean, reason: String): GrantPage {
        val group = authorizer.requireAdmin(actor, plant)
        val decision = OperationalGrantDecision.decide(
            requestId,
            account,
            action,
            enabled,
            reason,
            catalog = repository.catalog(),
            eligibleTarget = repository.isEligibleTarget(plant, account, actor),
        )
        repository.lockPlant(plant)
        val previous = repository.decision(plant, requestId)
        if (previous != null) {
            if (!previous.sameAs(decision)) conflict("Chave utilizada com outra decisão")
            return repository.page(plant)
        }
        repository.save(group, plant, decision)
        audit.record(actor, decision.auditAction().key, "$plant/$account/$action", "allowed", decision.reason.text)
        events.publishEvent(OperationalAccessDecided(plant, account, action, enabled))
        return repository.page(plant)
    }
}

@Service
class CorrectionAuditLog(private val audit: AuditLog) : CorrectionAudit {
    override fun record(actor: Actor, correction: Correction, target: String, reason: Reason) =
        audit.record(actor, correction.key, target, "allowed", reason.text)
}

@Service
class OperationAuditLog(private val audit: AuditLog) : OperationAudit {
    override fun record(actor: Actor, operation: AuditedOperation, target: String, detail: String) =
        audit.record(actor, operation.key, target, "allowed", detail)
}

/** Bloqueio da fábrica para os demais contextos, sempre dentro da transação do chamador. */
@Service
class PlantLocks(private val grants: OperationalGrantRepository) : PlantLock {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lock(plant: PlantId) = grants.lockPlant(plant)
}

@Service
class PlantDirectoryService(private val accounts: AccountReader, private val clock: Clock) : PlantDirectory {
    override fun timeZone(plant: PlantId): ZoneId = ZoneId.of(accounts.timeZone(plant) ?: DEFAULT_TIME_ZONE)

    override fun today(plant: PlantId): LocalDate = LocalDate.now(clock.withZone(timeZone(plant)))

    override fun plantActions(actor: Actor, plant: PlantId): Set<String> = accounts.plantActions(actor, plant).toSet()

    override fun plants(group: GroupId): List<PlantId> = accounts.plants(group)
}
