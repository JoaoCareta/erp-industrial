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
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.PermissionCatalog
import erp.access.domain.PlantUnit
import erp.access.domain.RevisionFacts
import erp.access.domain.TeamMember
import erp.access.domain.WorkContext
import erp.access.domain.WorkUnit
import erp.access.domain.groupWideOnly
import erp.access.domain.visibleActions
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
        val units = accounts.units(account)
        val plants = units.map { PlantId(it.id) }
        val authorities = policies.authorities(account, plants)
        val legacy = accounts.legacyActions(account, authorities.filterValues { !it.managed }.keys)
        val facts = policies.memberships(authorities)
        val listed = units.map { unit ->
            val plant = PlantId(unit.id)
            val person = checkNotNull(authorities[plant]) { "Conta fora do grupo da fábrica $plant" }
            person.group to unit(unit, person, legacy, facts)
        }
        return WorkContext(account, groupWideOnlyEverywhere(listed))
    }

    private fun unit(unit: PlantUnit, person: Authority, legacy: Map<PlantId, List<String>>, facts: Map<PlantId, RevisionFacts>): WorkUnit {
        val plant = PlantId(unit.id)
        val actions = person.visibleActions(legacy[plant].orEmpty())
        val team = person.scope(Permission.TEAM_OPEN)
        return WorkUnit(
            unit.id,
            unit.name,
            unit.groupName,
            actions,
            person.sectors.filter { team.allows(it.id) },
            unit.timeZone,
            person.managed,
            person.revision(plant, facts[plant].orEmpty()),
        )
    }

    /** As unidades da conta são todas do grupo dela. */
    private fun groupWideOnlyEverywhere(units: List<Pair<GroupId, WorkUnit>>): List<WorkUnit> {
        val group = units.firstOrNull()?.first ?: return emptyList()
        return groupWideOnly(units.map { it.second }, accounts.plants(group).map { it.value })
    }
}

/** Integrantes do setor. Os nomes são um campo protegido (`team.data.people`) do mesmo setor. */
@Service
class TeamQuery(private val accounts: AccountReader, private val authorizer: Authorizer) {
    @Transactional(readOnly = true)
    fun team(actor: Actor, plant: PlantId, sector: String): List<TeamMember> {
        if (!authorizer.scope(actor, Permission.TEAM_OPEN, plant).allowsField(Permission.TEAM_PEOPLE, sector)) return emptyList()
        return accounts.team(plant, sector)
    }
}
