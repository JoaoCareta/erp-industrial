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
