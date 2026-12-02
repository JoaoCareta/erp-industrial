package erp.access.application

import erp.access.api.PlantAccess
import erp.access.domain.Grant
import erp.access.domain.GrantPage
import erp.access.domain.OperationalGrantDecision
import erp.access.domain.TeamMember
import erp.access.domain.WorkUnit
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import java.util.UUID

interface GrantRepository {
    fun find(actor: Actor, action: String, plant: PlantId, sector: String?): Grant?
}

interface AccountReader {
    fun activeAccount(actor: Actor): UUID?

    fun units(account: UUID): List<WorkUnit>

    fun team(plant: PlantId, sector: String): List<TeamMember>

    fun timeZone(plant: PlantId): String?

    fun plantActions(actor: Actor, plant: PlantId): List<String>

    fun plants(group: GroupId): List<PlantId>
}

interface OperationalGrantRepository {
    fun catalog(): List<String>

    fun isEligibleTarget(plant: PlantId, account: UUID, requester: Actor): Boolean

    fun lockPlant(plant: PlantId)

    fun decision(plant: PlantId, requestId: UUID): OperationalGrantDecision?

    fun save(access: PlantAccess, decision: OperationalGrantDecision)

    fun page(plant: PlantId): GrantPage
}

/** Trilha de auditoria. As negativas passam por [DenialAudit], que as grava em transação própria. */
interface AuditLog {
    fun record(actor: String, action: String, target: String, result: String, reason: String)
}
