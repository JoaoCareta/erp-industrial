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

/**
 * Concede ou revoga ações operacionais de contas legadas, com motivo, chave de reenvio e trilha de auditoria.
 * Só o administrador da fábrica decide; contas gerenciadas usam a administração de usuários.
 */
@Service
class OperationalGrants(
    private val repository: OperationalGrantRepository,
    private val authorizer: AuthorizationService,
    private val gate: AdministrationGate,
) {
    @Transactional(readOnly = true)
    fun page(actor: Actor, plant: PlantId): GrantPage {
        authorizer.requireAdmin(actor, plant)
        return repository.page(plant)
    }

    /**
     * O bloqueio do grupo vem primeiro, o mesmo da administração de pessoas: quem decide continua administrador e a conta
     * continua elegível até o fim, e a chave de reenvio é conferida sob a mesma trava.
     */
    @Transactional
    fun decide(actor: Actor, plant: PlantId, account: UUID, action: String, requestId: UUID, enabled: Boolean, reason: String): GrantPage {
        val group = gate.lockedGroup(actor, plant)
        val decision = OperationalGrantDecision.decide(
            requestId,
            account,
            action,
            enabled,
            reason,
            catalog = repository.catalog(),
            eligibleTarget = repository.isEligibleTarget(plant, account, actor),
        )
        val previous = repository.decision(plant, requestId)
        if (previous != null) {
            if (!previous.sameAs(decision)) conflict("Chave utilizada com outra decisão")
            return repository.page(plant)
        }
        repository.save(group, plant, decision)
        val fact = OperationalAccessDecided(plant, account, action, enabled)
        gate.done(actor, decision.auditAction(), plant, "$account/$action", decision.reason.text, fact)
        return repository.page(plant)
    }
}
