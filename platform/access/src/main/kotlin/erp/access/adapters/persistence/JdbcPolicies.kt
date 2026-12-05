package erp.access.adapters.persistence

import erp.access.application.PolicyRepository
import erp.access.domain.Authority
import erp.access.domain.Decision
import erp.access.domain.PersonRule
import erp.access.domain.RevisionFacts
import erp.access.domain.Sector
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** Uma conta participa da fábrica por papel legado, escala de equipe legada ou política gerenciada. */
internal const val PLANT_MEMBERSHIP = """select plant_id,account_id from effective_role union
    select plant_id,account_id from team_member union select plant_id,account_id from user_policy"""

@Repository
class JdbcPolicyRepository(private val db: JdbcTemplate) : PolicyRepository {
    override fun account(actor: Actor): UUID? = db.queryForList(
        // A conta só vale com o emissor do seu grupo e com o cliente ativo (login por cliente, fase 1; suspensão, P6.6).
        """select a.id from account a join tenant t on t.group_id=a.group_id and t.issuer=a.issuer and t.active
        where a.issuer=? and a.subject=? and a.active""",
        UUID::class.java,
        actor.issuer,
        actor.subject,
    ).firstOrNull()

    override fun accountName(account: UUID): String = db.one("select name from account where id=?", String::class.java, account)

    override fun present(account: UUID, plant: PlantId): Boolean = db.one(
        """select count(*) from account a join plant p on p.group_id=a.group_id
            where a.id=? and p.id=? and a.active and exists(select 1 from ($PLANT_MEMBERSHIP) x where x.account_id=a.id and x.plant_id=p.id)""",
        Int::class.java,
        account,
        plant.value,
    ) > 0

    override fun sectors(plant: PlantId): List<Sector> = db.query(
        "select id,name,production_step from sector where plant_id=? order by name,id",
        { row, _ -> Sector(row.getString(1), row.getString(2), row.getBoolean(3)) },
        plant.value,
    )

    override fun plantsOf(account: UUID): List<PlantId> = db.queryForList(
        "select distinct plant_id from ($PLANT_MEMBERSHIP) x where account_id=?",
        String::class.java,
        account,
    ).filterNotNull().map(::PlantId)

    override fun load(account: UUID, plant: PlantId, knownSectors: List<Sector>?): Authority? {
        val group = db.queryForList(
            "select a.group_id from account a join plant p on p.group_id=a.group_id where p.id=? and a.id=? and a.active",
            String::class.java,
            plant.value,
            account,
        ).firstOrNull() ?: return null
        val managed = db.query(
            "select administrator from user_policy where plant_id=? and account_id=?",
            { row, _ -> row.getBoolean(1) },
            plant.value,
            account,
        ).firstOrNull()
        val administrator = managed ?: legacyAdministrator(account, plant)
        val isManaged = managed != null
        return Authority(
            account,
            GroupId(group),
            isManaged,
            administrator,
            knownSectors ?: sectors(plant),
            if (isManaged) personalRules(account, plant) else emptyList(),
            if (isManaged) inheritedRights(account, plant) else emptySet(),
            if (isManaged) emptySet() else legacyActions(account, plant),
            if (isManaged) unitWideRights(account, plant) else emptySet(),
        )
    }

    private fun legacyAdministrator(account: UUID, plant: PlantId): Boolean = db.one(
        "select count(*) from effective_role where account_id=? and plant_id=? and role_id='admin' and sector_id is null",
        Int::class.java,
        account,
        plant.value,
    ) > 0

    private fun personalRules(account: UUID, plant: PlantId): List<PersonRule> = db.query(
        "select permission_key,sector_id,decision from person_rule where plant_id=? and account_id=? order by permission_key,sector_scope",
        { row, _ -> PersonRule(row.getString(1), row.getString(2), stored<Decision>(row.getString(3))) },
        plant.value,
        account,
    )

    /** Direitos herdados das equipes e do perfil setorial, cada um com o setor da equipe. */
    private fun inheritedRights(account: UUID, plant: PlantId): Set<Pair<String, String>> = db.query(
        """select rt.permission_key,t.sector_id from access_team_member m
            join access_team t on t.id=m.team_id and t.plant_id=m.plant_id join access_team_right rt on rt.team_id=t.id
            where m.plant_id=? and m.account_id=?
            union select r.permission_key,t.sector_id from user_policy u
            join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id and f.scope='sectors'
            join access_profile_right r on r.profile_id=f.id
            join access_team_member m on m.plant_id=u.plant_id and m.account_id=u.account_id
            join access_team t on t.id=m.team_id and t.plant_id=m.plant_id
            where u.plant_id=? and u.account_id=?""",
        { row, _ -> row.getString(1) to row.getString(2) },
        plant.value,
        account,
        plant.value,
        account,
    ).toSet()

    /** Direitos do perfil que vale na unidade inteira. */
    private fun unitWideRights(account: UUID, plant: PlantId): Set<String> = db.queryForList(
        """select r.permission_key from user_policy u
            join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id and f.scope='unit'
            join access_profile_right r on r.profile_id=f.id where u.plant_id=? and u.account_id=?""",
        String::class.java,
        plant.value,
        account,
    ).filterNotNull().toSet()

    private fun legacyActions(account: UUID, plant: PlantId): Set<Pair<String, String?>> = db.query(
        "select distinct action,sector_id from effective_action where plant_id=? and account_id=?",
        { row, _ -> row.getString(1) to row.getString(2) },
        plant.value,
        account,
    ).toSet()

    override fun memberships(plant: PlantId, authority: Authority): RevisionFacts = if (authority.managed) {
        db.query(
            """select t.id,t.sector_id,t.revision,r.permission_key
                from access_team_member m join access_team t on t.id=m.team_id
                left join access_team_right r on r.team_id=t.id where m.plant_id=? and m.account_id=?
                order by t.id,r.permission_key""",
            { row, _ -> listOf(row.getString(1), row.getString(2), row.getInt(3), row.getString(4)) },
            plant.value,
            authority.accountId,
        ) + db.query(
            """select f.id,f.scope,f.revision,r.permission_key from user_policy u
                join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id
                left join access_profile_right r on r.profile_id=f.id where u.plant_id=? and u.account_id=? order by r.permission_key""",
            { row, _ -> listOf("profile", row.getString(1), row.getString(2), row.getInt(3), row.getString(4)) },
            plant.value,
            authority.accountId,
        )
    } else {
        db.queryForList(
            "select sector_id from team_member where plant_id=? and account_id=? order by sector_id",
            String::class.java,
            plant.value,
            authority.accountId,
        )
    }
}
