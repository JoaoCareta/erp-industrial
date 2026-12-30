package erp.access.adapters.persistence

import erp.access.application.PolicyRepository
import erp.access.domain.Authority
import erp.access.domain.RevisionFacts
import erp.access.domain.Sector
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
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

    /** A política gerenciada decide; sem ela, o papel legado, como em [authorities]. As fábricas são as de um grupo, poucas. */
    override fun administrators(plants: Collection<PlantId>): Map<PlantId, Set<UUID>> = db.query(
        """select p.id,a.id from plant p join account a on a.group_id=p.group_id and a.active
            left join user_policy u on u.plant_id=p.id and u.account_id=a.id
            where p.id in (${plants.joinToString(",") { "?" }}) and coalesce(u.administrator,exists(select 1 from effective_role r
                where r.account_id=a.id and r.plant_id=p.id and r.role_id='admin' and r.sector_id is null))""",
        { row, _ -> PlantId(row.getString(1)) to row.getObject(2, UUID::class.java) },
        *plants.map { it.value }.toTypedArray(),
    ).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

    override fun load(account: UUID, plant: PlantId, knownSectors: List<Sector>?): Authority? =
        db.authorities(account, listOf(plant), knownSectors)[plant]

    override fun authorities(account: UUID, plants: Collection<PlantId>): Map<PlantId, Authority> = db.authorities(account, plants, null)

    override fun memberships(authorities: Map<PlantId, Authority>): Map<PlantId, RevisionFacts> = db.memberships(authorities)
}
