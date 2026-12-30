package erp.access.adapters.persistence

import erp.access.application.AccountReader
import erp.access.application.AuditLog
import erp.access.application.PlantLockRepository
import erp.access.domain.AUDIT_DENIED
import erp.access.domain.AuditAction
import erp.access.domain.AuditEntry
import erp.access.domain.AuditFilter
import erp.access.domain.DEFAULT_TIME_ZONE
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.PlantUnit
import erp.access.domain.TeamMember
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Limits
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import erp.shared.web.ClientAddress
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Negativas repetidas da mesma pessoa, ação e alvo dentro desta janela somam numa linha só da auditoria. */
private val DENIAL_WINDOW: Duration = Duration.ofMinutes(1)

private const val HISTORY = """select id,occurred_at,actor_name,action,target,result,reason,ip,occurrences,last_at,
    exists(select 1 from account a where a.issuer=access_audit.issuer and a.subject=access_audit.actor
    and a.removed_at is not null) as actor_removed
    from access_audit where (plant_id=? or (plant_id is null and group_id=?)) and id<?"""

/** Quem fez a linha é a conta do grupo; a linha guarda a identidade dela no token, não o id. */
private const val DONE_BY = "(issuer,actor)=(select a.issuer,a.subject from account a where a.id=? and a.group_id=?)"

@Repository
class JdbcAuditLog(private val db: JdbcTemplate) : AuditLog {
    private val copy = LoggerFactory.getLogger("erp.audit")

    /** Grupo e fábrica vêm do começo do alvo; sem fábrica (login), o grupo é o da conta. */
    override fun record(actor: Actor, action: String, target: String, result: String, reason: String) {
        val correlation = UUID.randomUUID()
        db.update(
            """insert into access_audit(actor,issuer,actor_name,group_id,plant_id,action,target,result,reason,ip,correlation)
            select ?,?,(select left(name,?) from account where issuer=? and subject=? limit 1),
            coalesce(p.group_id,(select group_id from account where issuer=? and subject=? limit 1)),p.id,?,?,?,?,?,?
            from (select 1) one left join plant p on p.id=substring_index(?,'/',1)""",
            actor.subject,
            actor.issuer,
            Limits.NAME,
            actor.issuer,
            actor.subject,
            actor.issuer,
            actor.subject,
            action,
            target,
            result,
            reason,
            ClientAddress.current(),
            correlation,
            target,
        )
        // P4.6: o log `erp.audit`, que o envio do P6 leva para fora do servidor, aponta a linha pela correlação. Nenhum texto
        // vindo do pedido entra no log (injeção de linhas); o conteúdo fica na tabela, que só aceita inclusão.
        copy.info("audit correlation={} action={} result={}", correlation, action, result)
    }

    // ponytail: duas negativas simultâneas podem abrir duas linhas na mesma janela; o contador só evita a enxurrada.
    override fun denied(actor: Actor, action: String, target: String, reason: String) {
        // A busca não bloqueia: a transação do comando negado pode ter linhas da auditoria ainda abertas.
        val latest = db.query(
            """select id from access_audit where result='denied' and occurred_at>=utc_timestamp(6)-interval ? second
            and actor=? and issuer<=>? and action=? and target=? order by id desc limit 1""",
            { row, _ -> row.getLong(1) },
            DENIAL_WINDOW.seconds,
            actor.subject,
            actor.issuer,
            action,
            target,
        ).firstOrNull()
        val counted = latest != null &&
            db.update("update access_audit set occurrences=occurrences+1,last_at=utc_timestamp(6) where id=?", latest) == 1
        if (!counted) record(actor, action, target, AUDIT_DENIED, reason)
    }

    override fun history(group: GroupId, plant: PlantId, filter: AuditFilter, before: Long?, limit: Int): List<AuditEntry> {
        val (sql, args) = FilteredQuery(HISTORY, plant.value, group.value, before ?: Long.MAX_VALUE)
            .andAll(DONE_BY, filter.person?.let { listOf(it, group.value) })
            .and("occurred_at>=?", filter.start?.atOffset(ZoneOffset.UTC)?.toLocalDateTime())
            .and("occurred_at<?", filter.end?.atOffset(ZoneOffset.UTC)?.toLocalDateTime())
            .page("id desc", limit)
        return db.query(sql, { row, _ -> entry(row) }, *args)
    }

    private fun entry(row: ResultSet) = AuditEntry(
        row.getLong("id"),
        row.getObject("occurred_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC),
        row.getString("actor_name")?.let { Shown.Account(it, row.getBoolean("actor_removed")) },
        row.getString("action"),
        row.getString("target"),
        row.getString("result"),
        row.getString("reason"),
        row.getString("ip"),
        row.getInt("occurrences"),
        row.getObject("last_at", LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC),
    )

    override fun removedNames(plant: PlantId, ids: Set<UUID>, sectors: Set<String>): Map<String, String> {
        val records = ids.chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select record_id,json_value(snapshot,'$.name') from removed_record
                where plant_id=? and kind in ('profile','team') and record_id in (${marks(chunk)})""",
                { row, _ -> row.getObject(1, UUID::class.java).toString() to row.getString(2) },
                plant.value,
                *chunk.toTypedArray(),
            )
        }
        return records.toMap() + removedSectors(plant, sectors)
    }

    /**
     * O setor excluído não deixa arquivo: o nome vem da linha `sector.create` do histórico, a mais recente. Só o código que
     * já não está na fábrica é procurado, então a página que não cita setor excluído não varre o histórico.
     */
    private fun removedSectors(plant: PlantId, sectors: Set<String>): Map<String, String> {
        val live = sectors.chunked(IN_CHUNK).flatMap { chunk ->
            db.queryForList(
                "select id from sector where plant_id=? and id in (${marks(chunk)})",
                String::class.java,
                plant.value,
                *chunk.toTypedArray(),
            )
        }
        return (sectors - live.toSet()).map { "$plant/$it" }.chunked(IN_CHUNK).flatMap { targets ->
            db.query(
                "select target,reason from access_audit where plant_id=? and action=? and target in (${marks(targets)}) order by id",
                { row, _ -> row.getString(1).substringAfter('/') to row.getString(2) },
                plant.value,
                AuditAction.SECTOR_CREATE.key,
                *targets.toTypedArray(),
            )
        }.toMap()
    }
}

private fun marks(values: List<*>) = values.joinToString(",") { "?" }

@Repository
class JdbcAccountReader(private val db: JdbcTemplate) : AccountReader {
    override fun units(account: UUID): List<PlantUnit> = db.query(
        """select p.id,p.name,g.name as group_name,coalesce(c.time_zone,?) as zone,t.finance_url
            from plant p join business_group g on g.id=p.group_id left join plant_calendar c on c.plant_id=p.id
            left join tenant t on t.group_id=p.group_id
            join account a on a.group_id=p.group_id and a.active and a.id=?
            where exists(select 1 from effective_role r where r.plant_id=p.id and r.account_id=a.id)
              or exists(select 1 from user_policy u where u.plant_id=p.id and u.account_id=a.id)
            order by p.name,p.id""",
        { row, _ ->
            PlantUnit(
                PlantId(row.getString("id")),
                row.getString("name"),
                row.getString("group_name"),
                row.getString("zone"),
                row.getString("finance_url"),
            )
        },
        DEFAULT_TIME_ZONE,
        account,
    )

    override fun legacyActions(account: UUID, plants: Collection<PlantId>): Map<PlantId, List<String>> = if (plants.isEmpty()) {
        emptyMap()
    } else {
        db.query(
            """select distinct plant_id,action from effective_action
                where account_id=? and plant_id in (${plants.joinToString(",") { "?" }})
                and (sector_id is null or action not in (select action from operational_action))
                and action<>? and action not like 'admin.%'
                order by action""",
            { row, _ -> PlantId(row.getString(1)) to row.getString(2) },
            account,
            *plants.map { it.value }.toTypedArray(),
            OPERATIONS_ADMINISTRATION,
        ).groupBy({ it.first }, { it.second })
    }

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
class JdbcPlantLockRepository(private val db: JdbcTemplate) : PlantLockRepository {
    override fun lockPlant(plant: PlantId) {
        db.update("insert into plant_lock(plant_id) values(?) on duplicate key update plant_id=values(plant_id)", plant.value)
    }
}
