package erp.access.adapters.persistence

import erp.access.application.AccountReader
import erp.access.application.AuditLog
import erp.access.application.OperationalGrantRepository
import erp.access.domain.AccountGrant
import erp.access.domain.AuditEntry
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.GrantPage
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.OperationalGrantDecision
import erp.access.domain.PlantUnit
import erp.access.domain.TeamMember
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.web.ClientAddress
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

private val LINE_BREAK = Regex("[\r\n]")

@Repository
class JdbcAuditLog(private val db: JdbcTemplate) : AuditLog {
    private val copy = LoggerFactory.getLogger("erp.audit")

    /** Grupo e fábrica vêm do começo do alvo; sem fábrica (login), o grupo é o da conta. */
    override fun record(actor: Actor, action: String, target: String, result: String, reason: String) {
        db.update(
            """insert into access_audit(actor,issuer,actor_name,group_id,plant_id,action,target,result,reason,ip,correlation)
            select ?,?,(select left(name,160) from account where issuer=? and subject=? limit 1),
            coalesce(p.group_id,(select group_id from account where issuer=? and subject=? limit 1)),p.id,?,?,?,?,?,?
            from (select 1) one left join plant p on p.id=substring_index(?,'/',1)""",
            actor.subject,
            actor.issuer,
            actor.issuer,
            actor.subject,
            actor.issuer,
            actor.subject,
            action,
            target,
            result,
            reason,
            ClientAddress.current(),
            UUID.randomUUID(),
            target,
        )
        // P4.6: a mesma linha sai no log `erp.audit`, que o envio do P6 leva para fora do servidor.
        copy.info(
            "actor={} issuer={} action={} target={} result={} ip={}",
            actor.subject,
            actor.issuer,
            action,
            target.replace(LINE_BREAK, "_"),
            result,
            ClientAddress.current(),
        )
    }

    // ponytail: duas negativas simultâneas podem abrir duas linhas na mesma janela; o contador só evita a enxurrada.
    override fun denied(actor: Actor, action: String, target: String, reason: String) {
        // A busca não bloqueia: a transação do comando negado pode ter linhas da auditoria ainda abertas.
        val latest = db.query(
            """select id from access_audit where result='denied' and occurred_at>=utc_timestamp(6)-interval 1 minute
            and actor=? and issuer<=>? and action=? and target=? order by id desc limit 1""",
            { row, _ -> row.getLong(1) },
            actor.subject,
            actor.issuer,
            action,
            target,
        ).firstOrNull()
        val counted = latest != null &&
            db.update("update access_audit set occurrences=occurrences+1,last_at=utc_timestamp(6) where id=?", latest) == 1
        if (!counted) record(actor, action, target, "denied", reason)
    }

    override fun history(group: GroupId, plant: PlantId, before: Long?, limit: Int): List<AuditEntry> = db.query(
        """select id,occurred_at,actor_name,action,target,result,reason,ip,occurrences,last_at from access_audit
        where (plant_id=? or (plant_id is null and group_id=?)) and id<coalesce(?,9223372036854775807)
        order by id desc limit ?""",
        { row, _ ->
            AuditEntry(
                row.getLong("id"),
                row.getObject("occurred_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC),
                row.getString("actor_name"),
                row.getString("action"),
                row.getString("target"),
                row.getString("result"),
                row.getString("reason"),
                row.getString("ip"),
                row.getInt("occurrences"),
                row.getObject("last_at", LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC),
            )
        },
        plant.value,
        group.value,
        before,
        limit,
    )
}

@Repository
class JdbcAccountReader(private val db: JdbcTemplate) : AccountReader {
    override fun units(account: UUID): List<PlantUnit> = db.query(
        """select p.id,p.name,g.name as group_name,coalesce(c.time_zone,?) as zone
            from plant p join business_group g on g.id=p.group_id left join plant_calendar c on c.plant_id=p.id
            join account a on a.group_id=p.group_id and a.active and a.id=?
            where exists(select 1 from effective_role r where r.plant_id=p.id and r.account_id=a.id)
              or exists(select 1 from user_policy u where u.plant_id=p.id and u.account_id=a.id)
            order by p.name,p.id""",
        { row, _ -> PlantUnit(row.getString("id"), row.getString("name"), row.getString("group_name"), row.getString("zone")) },
        DEFAULT_TIME_ZONE,
        account,
    )

    override fun legacyActions(account: UUID, plant: PlantId): List<String> = db.queryForList(
        """select distinct action from effective_action
            where account_id=? and plant_id=? and (sector_id is null or action not in (select action from operational_action))
            and action<>? and action not like 'admin.%'
            order by action""",
        String::class.java,
        account,
        plant.value,
        OPERATIONS_ADMINISTRATION,
    ).filterNotNull()

    override fun timeZone(plant: PlantId): String? =
        db.queryForList("select time_zone from plant_calendar where plant_id=?", String::class.java, plant.value).singleOrNull()

    override fun plants(group: GroupId): List<PlantId> =
        db.queryForList("select id from plant where group_id=?", String::class.java, group.value).filterNotNull().map(::PlantId)

    override fun plantActions(actor: Actor, plant: PlantId): List<String> = db.queryForList(
        "select distinct action from effective_action where issuer=? and subject=? and plant_id=? and sector_id is null",
        String::class.java,
        actor.issuer,
        actor.subject,
        plant.value,
    ).filterNotNull()

    override fun team(plant: PlantId, sector: String): List<TeamMember> = db.query(
        """select a.id, a.name, group_concat(r.name order by r.name separator ' · ') as role
            from (select old.plant_id,old.sector_id,old.account_id from team_member old
                where not exists(select 1 from user_policy p where p.account_id=old.account_id and p.plant_id=old.plant_id)
                union select m.plant_id,t.sector_id,m.account_id from access_team_member m join access_team t on t.id=m.team_id) m
            join account a on a.id=m.account_id
            left join assignment b on b.account_id=m.account_id and b.plant_id=m.plant_id and b.sector_id=m.sector_id
            left join job_role r on r.id=b.role_id
            where m.plant_id=? and m.sector_id=? and a.active
            group by a.id,a.name order by a.name,a.id""",
        { row, _ -> TeamMember(row.getObject("id", UUID::class.java), row.getString("name"), row.getString("role")) },
        plant.value,
        sector,
    )
}

@Repository
class JdbcOperationalGrantRepository(private val db: JdbcTemplate) : OperationalGrantRepository {
    private val eligibleAccounts = """select distinct a.id,a.name from effective_role r join account a on a.id=r.account_id
        where r.plant_id=?
        and not exists(select 1 from user_policy managed where managed.plant_id=r.plant_id and managed.account_id=r.account_id)
        and not exists(select 1 from effective_role admin where admin.plant_id=r.plant_id
        and admin.account_id=r.account_id and admin.role_id='admin')"""

    override fun catalog(): List<String> = db.queryForList(
        "select action from operational_action where action<>? order by action",
        String::class.java,
        OPERATIONS_ADMINISTRATION,
    ).filterNotNull()

    override fun isEligibleTarget(plant: PlantId, account: UUID, requester: Actor) = db.queryForList(
        "$eligibleAccounts and a.id=? and not(a.issuer=? and a.subject=?)",
        plant.value,
        account,
        requester.issuer,
        requester.subject,
    ).isNotEmpty()

    override fun lockPlant(plant: PlantId) {
        db.queryForObject("select id from plant where id=? for update", String::class.java, plant.value)
    }

    override fun decision(plant: PlantId, requestId: UUID): OperationalGrantDecision? = db.query(
        "select account_id,action,enabled,reason from operational_decision where plant_id=? and request_id=?",
        { row, _ ->
            OperationalGrantDecision(
                requestId,
                row.getObject("account_id", UUID::class.java),
                row.getString("action"),
                row.getBoolean("enabled"),
                Reason.of(row.getString("reason")),
            )
        },
        plant.value,
        requestId,
    ).firstOrNull()

    override fun save(group: GroupId, plant: PlantId, decision: OperationalGrantDecision) {
        db.update(
            "insert into operational_decision(plant_id,request_id,account_id,action,enabled,reason) values(?,?,?,?,?,?)",
            plant.value,
            decision.requestId,
            decision.account,
            decision.action,
            decision.enabled,
            decision.reason.text,
        )
        db.update(
            """insert into operational_grant(group_id,plant_id,account_id,action,enabled) values(?,?,?,?,?)
                on duplicate key update enabled=values(enabled)""",
            group.value,
            plant.value,
            decision.account,
            decision.action,
            decision.enabled,
        )
    }

    override fun page(plant: PlantId): GrantPage {
        val actions = catalog()
        val accounts = db.query("$eligibleAccounts order by a.name,a.id", { row, _ ->
            val id = row.getObject("id", UUID::class.java)
            AccountGrant(id, row.getString("name"), grantedActions(plant, id).filter { it in actions })
        }, plant.value)
        return GrantPage(actions, accounts)
    }

    private fun grantedActions(plant: PlantId, account: UUID) = db.queryForList(
        "select distinct action from effective_action where plant_id=? and account_id=? and sector_id is null order by action",
        String::class.java,
        plant.value,
        account,
    ).filterNotNull()
}
