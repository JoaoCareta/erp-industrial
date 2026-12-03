package erp.access.adapters.persistence

import erp.access.application.AccountRepository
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
class JdbcAccounts(private val db: JdbcTemplate) : AccountRepository {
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
        """select a.name,a.directory_login,a.email,coalesce(p.revision,(select max(u.revision) from user_policy u where u.account_id=a.id),0)
            from account a left join user_policy p on p.account_id=a.id and p.plant_id=? where a.id=? and a.active""",
        { row, _ -> PersonRecord(row.getString(1), row.getString(2).orEmpty(), row.getInt(4), row.getString(3).orEmpty()) },
        plant.value,
        account,
    ).firstOrNull()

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

    override fun createAccount(account: UUID, group: GroupId, identity: Actor, name: String, login: String, email: String?) {
        db.update(
            "insert into account(id,group_id,issuer,subject,name,directory_login,email) values(?,?,?,?,?,?,?)",
            account,
            group.value,
            identity.issuer,
            identity.subject,
            name,
            login,
            email,
        )
    }

    override fun renameAccount(account: UUID, name: String, login: String?, email: String?) {
        db.update("update account set name=?,directory_login=?,email=? where id=?", name, login, email, account)
    }

    override fun removeAccount(account: UUID) {
        db.update(
            "update access_team t set revision=revision+1 where exists(select 1 from access_team_member m where m.team_id=t.id and m.account_id=?)",
            account,
        )
        db.update(
            """insert into removed_record(kind,plant_id,record_id,snapshot)
            select 'account',null,a.id,json_object('name',a.name,'login',a.directory_login,'email',a.email,
                'policies',(select json_arrayagg(json_object('plant',u.plant_id,'administrator',u.administrator is true,
                    'profile',u.profile_id,'revision',u.revision)) from user_policy u where u.account_id=a.id),
                'teams',(select json_arrayagg(m.team_id) from access_team_member m where m.account_id=a.id),
                'rules',(select json_arrayagg(json_object('plant',r.plant_id,'permission',r.permission_key,'sector',r.sector_id,
                    'decision',r.decision,'scope',r.sector_scope)) from person_rule r where r.account_id=a.id))
            from account a where a.id=?""",
            account,
        )
        db.update("delete from user_policy where account_id=?", account)
        db.update("update account set active=false,removed_at=utc_timestamp(6),directory_login=null,email=null where id=?", account)
    }
}
