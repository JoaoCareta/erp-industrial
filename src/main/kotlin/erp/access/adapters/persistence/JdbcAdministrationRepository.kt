package erp.access.adapters.persistence

import erp.access.application.AdministrationRepository
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcAdministrationRepository(private val db: JdbcTemplate) : AdministrationRepository {
    override fun lockGroup(plant: PlantId): GroupId? = db.queryForList(
        "select id from business_group where id=(select group_id from plant where id=?) for update",
        String::class.java,
        plant.value,
    ).firstOrNull()?.let(::GroupId)

    override fun people(group: GroupId, plant: PlantId): List<UUID> = db.queryForList(
        """select a.id from account a where a.active and a.group_id=?
            and exists(select 1 from ($PLANT_MEMBERSHIP) x where x.plant_id=? and x.account_id=a.id) order by a.name,a.id""",
        UUID::class.java,
        group.value,
        plant.value,
    ).filterNotNull()

    override fun person(plant: PlantId, account: UUID): PersonRecord? = db.query(
        """select a.name,a.directory_login,coalesce(p.revision,(select max(u.revision) from user_policy u where u.account_id=a.id),0)
            from account a left join user_policy p on p.account_id=a.id and p.plant_id=? where a.id=? and a.active""",
        { row, _ -> PersonRecord(row.getString(1), row.getString(2).orEmpty(), row.getInt(3)) },
        plant.value,
        account,
    ).firstOrNull()

    override fun personTeams(plant: PlantId, account: UUID): Set<UUID> = db.queryForList(
        "select team_id from access_team_member where plant_id=? and account_id=? order by team_id",
        UUID::class.java,
        plant.value,
        account,
    ).filterNotNull().toSet()

    override fun teams(plant: PlantId): List<UUID> =
        db.queryForList("select id from access_team where plant_id=? order by name,id", UUID::class.java, plant.value).filterNotNull()

    override fun team(plant: PlantId, id: UUID): AdminTeam? {
        val rights = db.queryForList(
            """select r.permission_key from access_team_right r join access_team t on t.id=r.team_id
                where t.plant_id=? and t.id=? order by r.permission_key""",
            String::class.java,
            plant.value,
            id,
        ).filterNotNull().toSet()
        val members = db.queryForList(
            "select account_id from access_team_member where plant_id=? and team_id=? order by account_id",
            UUID::class.java,
            plant.value,
            id,
        ).filterNotNull().toSet()
        return db.query(
            "select name,sector_id,revision from access_team where plant_id=? and id=?",
            { row, _ -> AdminTeam(id, row.getString(1), row.getString(2), rights, members, row.getInt(3)) },
            plant.value,
            id,
        ).firstOrNull()
    }

    override fun profiles(plant: PlantId): List<AdminProfile> = db.queryForList(
        "select id from access_profile where plant_id=? order by name,id",
        UUID::class.java,
        plant.value,
    ).filterNotNull().mapNotNull { profile(plant, it) }

    override fun profile(plant: PlantId, id: UUID): AdminProfile? {
        val rights = db.queryForList(
            "select permission_key from access_profile_right where profile_id=? order by permission_key",
            String::class.java,
            id,
        ).filterNotNull().toSet()
        return db.query(
            "select name,description,scope,revision from access_profile where plant_id=? and id=?",
            { row, _ -> AdminProfile(id, row.getString(1), row.getString(2), row.getString(3), rights, row.getInt(4)) },
            plant.value,
            id,
        ).firstOrNull()
    }

    override fun personProfile(plant: PlantId, account: UUID): UUID? = db.queryForList(
        "select profile_id from user_policy where plant_id=? and account_id=?",
        UUID::class.java,
        plant.value,
        account,
    ).firstOrNull()

    override fun setProfile(plant: PlantId, account: UUID, profile: UUID?) {
        db.update("update user_policy set profile_id=? where plant_id=? and account_id=?", profile, plant.value, account)
    }

    private fun replaceProfileRights(id: UUID, rights: Set<String>) {
        db.update("delete from access_profile_right where profile_id=?", id)
        for (key in rights) db.update("insert into access_profile_right(profile_id,permission_key) values(?,?)", id, key)
    }

    override fun createProfile(plant: PlantId, input: ProfileInput, id: UUID) {
        db.update(
            "insert into access_profile(id,plant_id,name,description,scope) values(?,?,?,?,?)",
            id,
            plant.value,
            input.trimmedName,
            input.trimmedDescription,
            input.scope,
        )
        replaceProfileRights(id, input.rights)
    }

    override fun updateProfile(plant: PlantId, input: ProfileInput, id: UUID) {
        db.update(
            "update access_profile set name=?,description=?,scope=?,revision=revision+1 where plant_id=? and id=?",
            input.trimmedName,
            input.trimmedDescription,
            input.scope,
            plant.value,
            id,
        )
        replaceProfileRights(id, input.rights)
        db.update("update user_policy set revision=revision+1 where plant_id=? and profile_id=?", plant.value, id)
    }

    override fun removeProfile(plant: PlantId, id: UUID) {
        db.update("update user_policy set profile_id=null,revision=revision+1 where plant_id=? and profile_id=?", plant.value, id)
        db.update("delete from access_profile where plant_id=? and id=?", plant.value, id)
    }

    override fun hasPolicy(plant: PlantId, account: UUID) = db.queryForObject(
        "select count(*) from user_policy where plant_id=? and account_id=?",
        Int::class.java,
        plant.value,
        account,
    )!! > 0

    override fun accountExists(account: UUID) = db.queryForObject("select count(*) from account where id=?", Int::class.java, account)!! > 0

    override fun loginTaken(issuer: String, login: String, account: UUID) = db.queryForObject(
        "select count(*) from account where issuer=? and lower(directory_login)=lower(?) and id<>?",
        Int::class.java,
        issuer,
        login,
        account,
    )!! > 0

    override fun identity(account: UUID): Actor =
        db.query("select issuer,subject from account where id=?", { row, _ -> Actor(row.getString(1), row.getString(2)) }, account).single()

    override fun createAccount(account: UUID, group: GroupId, identity: Actor, name: String, login: String) {
        db.update(
            "insert into account(id,group_id,issuer,subject,name,directory_login) values(?,?,?,?,?,?)",
            account,
            group.value,
            identity.issuer,
            identity.subject,
            name,
            login,
        )
    }

    override fun renameAccount(account: UUID, name: String, login: String?) {
        db.update("update account set name=?,directory_login=? where id=?", name, login, account)
    }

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
                rule.decision,
            )
        }
    }

    override fun addMember(plant: PlantId, team: UUID, account: UUID) {
        db.update("insert into access_team_member(plant_id,team_id,account_id) values(?,?,?)", plant.value, team, account)
    }

    override fun removeMember(plant: PlantId, team: UUID, account: UUID) {
        db.update("delete from access_team_member where plant_id=? and team_id=? and account_id=?", plant.value, team, account)
    }

    override fun advanceTeam(plant: PlantId, team: UUID) {
        db.update("update access_team set revision=revision+1 where plant_id=? and id=?", plant.value, team)
    }

    override fun removeAccount(account: UUID) {
        db.update(
            "update access_team t set revision=revision+1 where exists(select 1 from access_team_member m where m.team_id=t.id and m.account_id=?)",
            account,
        )
        db.update("delete from user_policy where account_id=?", account)
        db.update("update account set active=false,removed_at=utc_timestamp(6) where id=?", account)
    }

    override fun createSector(plant: PlantId, id: String, name: String) {
        db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant.value, id, name)
    }

    override fun sectorInUse(plant: PlantId, id: String) = db.queryForObject(
        """select exists(select 1 from access_team where plant_id=? and sector_id=?)
            or exists(select 1 from person_rule where plant_id=? and sector_id=?)
            or exists(select 1 from team_member where plant_id=? and sector_id=?)
            or exists(select 1 from assignment where plant_id=? and sector_id=?)""",
        Boolean::class.java,
        plant.value, id, plant.value, id, plant.value, id, plant.value, id,
    ) == true

    override fun removeSector(plant: PlantId, id: String) {
        db.update("delete from sector where plant_id=? and id=?", plant.value, id)
    }

    override fun createTeam(plant: PlantId, id: UUID, sector: String, name: String) {
        db.update("insert into access_team(id,plant_id,sector_id,name) values(?,?,?,?)", id, plant.value, sector, name)
    }

    override fun updateTeam(plant: PlantId, id: UUID, sector: String, name: String) {
        db.update("update access_team set name=?,sector_id=?,revision=revision+1 where plant_id=? and id=?", name, sector, plant.value, id)
    }

    override fun replaceRights(team: UUID, rights: Set<String>) {
        db.update("delete from access_team_right where team_id=?", team)
        for (key in rights) db.update("insert into access_team_right(team_id,permission_key) values(?,?)", team, key)
    }

    override fun removeTeam(plant: PlantId, id: UUID) {
        db.update(
            """update user_policy p set revision=revision+1 where p.plant_id=? and exists(
                select 1 from access_team_member m where m.account_id=p.account_id and m.team_id=?)""",
            plant.value,
            id,
        )
        db.update("delete from access_team where plant_id=? and id=?", plant.value, id)
    }
}
