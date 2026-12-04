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
