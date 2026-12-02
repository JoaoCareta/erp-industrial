package erp.access.application

import erp.access.api.Authorizer
import erp.access.api.PlantAccess
import erp.access.api.PlantDirectory
import erp.access.api.PlantLock
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.GrantPage
import erp.access.domain.OperationalGrantDecision
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantChanged
import erp.shared.kernel.PlantId
import erp.shared.kernel.conflict
import erp.shared.kernel.forbidden
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneId
import java.util.UUID

/** Registra negativas em transação própria, para que sobrevivam ao rollback do comando negado. */
@Service
class DenialAudit(private val audit: AuditLog) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun record(actor: String, action: String, target: String) = audit.record(actor, action, target, "denied", "Sem acesso efetivo")
}

/** Verifica a conta e a concessão vigentes no banco a cada operação protegida e registra as negativas. */
@Service
class AuthorizationService(private val grants: GrantRepository, private val denials: DenialAudit) : Authorizer {
    override fun require(actor: Actor, action: String, plant: PlantId): PlantAccess = require(actor, action, plant, null)

    fun require(actor: Actor, action: String, plant: PlantId, sector: String?): PlantAccess {
        val grant = grants.find(actor, action, plant, sector)
        if (grant == null) {
            denials.record(actor.subject, action, "$plant/${sector.orEmpty()}")
            forbidden()
        }
        return PlantAccess(plant, grant.group, actor, grant.accountName)
    }
}

/** Unidades, ações e setores da conta autenticada, usados para montar a estação de trabalho. */
@Service
class WorkContextQuery(private val accounts: AccountReader, private val denials: DenialAudit) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun context(actor: Actor): WorkContext {
        val account = accounts.activeAccount(actor)
        if (account == null) {
            denials.record(actor.subject, "context.read", "login")
            forbidden()
        }
        return WorkContext(account, accounts.units(account))
    }
}

@Service
class TeamQuery(private val accounts: AccountReader) {
    fun team(plant: PlantId, sector: String): List<TeamMember> = accounts.team(plant, sector)
}

/** Concede ou revoga ações operacionais com motivo, chave de reenvio e trilha de auditoria. */
@Service
class OperationalGrants(
    private val repository: OperationalGrantRepository,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    fun page(plant: PlantId): GrantPage = repository.page(plant)

    /** O bloqueio da fábrica serializa as decisões e a verificação da chave de reenvio. */
    @Transactional
    fun decide(access: PlantAccess, account: UUID, action: String, requestId: UUID, enabled: Boolean, reason: String): GrantPage {
        events.publishEvent(PlantChanged(access.plant))
        val decision = OperationalGrantDecision.decide(
            requestId,
            account,
            action,
            enabled,
            reason,
            catalog = repository.catalog(),
            eligibleTarget = repository.isEligibleTarget(access.plant, account, access.actor),
        )
        repository.lockPlant(access.plant)
        val previous = repository.decision(access.plant, requestId)
        if (previous != null) {
            if (!previous.sameAs(decision)) conflict("Chave utilizada com outra decisão")
            return repository.page(access.plant)
        }
        repository.save(access, decision)
        audit.record(access.actor.subject, decision.auditAction(), "${access.plant}/$account/$action", "allowed", decision.reason.text)
        return repository.page(access.plant)
    }
}

/** Bloqueio da fábrica para os demais contextos, sempre dentro da transação do chamador. */
@Service
class PlantLocks(private val grants: OperationalGrantRepository) : PlantLock {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lock(plant: PlantId) = grants.lockPlant(plant)
}

@Service
class PlantDirectoryService(private val accounts: AccountReader) : PlantDirectory {
    override fun timeZone(plant: PlantId): ZoneId = ZoneId.of(accounts.timeZone(plant) ?: DEFAULT_TIME_ZONE)

    override fun plantActions(actor: Actor, plant: PlantId): Set<String> = accounts.plantActions(actor, plant).toSet()

    override fun plants(group: GroupId): List<PlantId> = accounts.plants(group)
}
