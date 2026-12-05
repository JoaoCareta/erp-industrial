package erp.access.adapters.persistence

import erp.access.application.PersonPolicyRepository
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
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
