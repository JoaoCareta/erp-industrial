package erp.access.adapters.persistence

import erp.access.application.PersonPolicyRepository
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.JoiningMember
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcPersonPolicies(private val db: JdbcTemplate) : PersonPolicyRepository {
    override fun personTeams(plant: PlantId, account: UUID): Set<UUID> = db.queryForList(
        "select team_id from access_team_member where plant_id=? and account_id=? order by team_id",
        UUID::class.java,
        plant.value,
        account,
    ).filterNotNull().toSet()

    override fun personProfile(plant: PlantId, account: UUID): UUID? = db.queryForList(
        "select profile_id from user_policy where plant_id=? and account_id=?",
        UUID::class.java,
        plant.value,
        account,
    ).firstOrNull()

    override fun setProfile(plant: PlantId, account: UUID, profile: UUID?) {
        db.update("update user_policy set profile_id=? where plant_id=? and account_id=?", profile, plant.value, account)
    }

    override fun hasPolicy(plant: PlantId, account: UUID) = db.one(
        "select count(*) from user_policy where plant_id=? and account_id=?",
        Int::class.java,
        plant.value,
        account,
    ) > 0

    /** Presença como em `JdbcPolicies.present`; administrador e revisão como a ficha legada os mostra. */
    override fun joining(plant: PlantId, accounts: Collection<UUID>): Map<UUID, JoiningMember> =
        accounts.chunked(IN_CHUNK).flatMap { chunk ->
            val ids = chunk.joinToString(",") { "?" }
            val old = db.query(
                "select distinct account_id,action,sector_id from effective_action where plant_id=? and account_id in ($ids)",
                { row, _ -> row.getObject(1, UUID::class.java) to (row.getString(2) to row.getString(3)) },
                plant.value,
                *chunk.toTypedArray(),
            ).groupBy({ it.first }, { it.second })
            db.query(
                """select a.id,exists(select 1 from user_policy u where u.plant_id=p.id and u.account_id=a.id),
                    exists(select 1 from effective_role r where r.account_id=a.id and r.plant_id=p.id and r.role_id='admin' and r.sector_id is null),
                    coalesce((select max(u.revision) from user_policy u where u.account_id=a.id),0)
                    from account a join plant p on p.group_id=a.group_id where p.id=? and a.id in ($ids) and a.active
                    and exists(select 1 from ($PLANT_MEMBERSHIP) x where x.account_id=a.id and x.plant_id=p.id)""",
                { row, _ ->
                    val id = row.getObject(1, UUID::class.java)
                    id to JoiningMember(row.getBoolean(2), row.getBoolean(3), row.getInt(4), old[id].orEmpty().toSet())
                },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.toMap()

    override fun createPolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int?) {
        if (revision == null) {
            db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,?)", plant.value, account, administrator)
        } else {
            db.update(
                "insert into user_policy(plant_id,account_id,administrator,revision) values(?,?,?,?)",
                plant.value,
                account,
                administrator,
                revision,
            )
        }
    }

    override fun savePolicy(plant: PlantId, account: UUID, administrator: Boolean, revision: Int) {
        db.update(
            """insert into user_policy(plant_id,account_id,administrator,revision) values(?,?,?,?)
                on duplicate key update administrator=values(administrator),revision=values(revision)""",
            plant.value,
            account,
            administrator,
            revision,
        )
    }

    override fun advancePolicy(plant: PlantId, account: UUID) {
        db.update("update user_policy set revision=revision+1 where plant_id=? and account_id=?", plant.value, account)
    }

    override fun advanceOtherPolicies(account: UUID, plant: PlantId) {
        db.update("update user_policy set revision=revision+1 where account_id=? and plant_id<>?", account, plant.value)
    }

    override fun replaceRules(plant: PlantId, account: UUID, rules: List<PersonRule>) {
        db.update("delete from person_rule where plant_id=? and account_id=?", plant.value, account)
        for (rule in rules) {
            db.update(
                "insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,?)",
                plant.value,
                account,
                rule.key,
                rule.sectorId,
                rule.decision.key,
            )
        }
    }
}
