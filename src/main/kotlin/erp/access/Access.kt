package erp.access

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class Audit(private val db: JdbcTemplate) {
    fun record(actor: String, action: String, target: String, result: String, reason: String) {
        db.update("insert into access_audit(actor,action,target,result,reason,correlation) values (?,?,?,?,?,?)",
            actor, action, target, result, reason, UUID.randomUUID())
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun denied(actor: String, action: String, target: String) = record(actor, action, target, "denied", "Sem acesso efetivo")
}

/** Verifica a conta e a concessão vigentes no banco a cada operação protegida. */
@Service
class Access(private val db: JdbcTemplate, private val audit: Audit, private val policies: PlantPolicies) {
    private fun deny(jwt: Jwt, action: String, target: String): Nothing {
        audit.denied(jwt.subject, action, target)
        throw ResponseStatusException(HttpStatus.FORBIDDEN)
    }
    private fun authority(jwt: Jwt, plant: String): Authority {
        val id = policies.account(jwt.issuer.toString(),jwt.subject) ?: deny(jwt,"context.read",plant)
        return policies.load(id,plant) ?: deny(jwt,"context.read",plant)
    }
    @Transactional(readOnly=true)
    fun managed(jwt: Jwt, plant: String) = authority(jwt,plant).managed
    @Transactional(readOnly=true)
    fun requireAdmin(jwt: Jwt, plant: String): String {
        val person = authority(jwt,plant)
        if (!person.administrator) deny(jwt,"admin.open",plant)
        return person.groupId
    }
    @Transactional(readOnly=true)
    fun availableScope(jwt: Jwt, action: String, plant: String): RecordScope {
        val person = authority(jwt,plant)
        if (!policies.present(person.accountId,plant)) deny(jwt,"context.read",plant)
        return person.scope(action)
    }
    @Transactional(readOnly=true)
    fun scope(jwt: Jwt, action: String, plant: String): RecordScope {
        val grant = authority(jwt,plant).scope(action)
        if (!grant.unrestricted && grant.sectors.isEmpty()) deny(jwt,action,plant)
        return grant
    }
    @Transactional(readOnly=true)
    fun unitScope(jwt: Jwt, action: String, plant: String): RecordScope {
        val grant = scope(jwt,action,plant)
        if (!grant.unrestricted) deny(jwt,action,plant)
        return grant
    }
    /** Used after authenticating the administrator; the target identity never replaces the caller. */
    @Transactional(readOnly=true)
    fun scopeForPerson(plant: String, id: UUID, action: String): RecordScope {
        if (!policies.present(id,plant)) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        return policies.load(id,plant)?.scope(action) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }
    @Transactional(readOnly=true)
    fun requireUnprojected(jwt: Jwt, plant: String, module: String) {
        val person = authority(jwt,plant)
        if (!person.managed || person.administrator) return
        val model = PermissionCatalog.modules.find { it.id==module } ?: deny(jwt,module,plant)
        val grant = person.scope("$module.open")
        if (!grant.unrestricted || !model.fields.all { grant.allowsField(it.key) }) deny(jwt,module,plant)
    }
    @Transactional(readOnly=true)
    fun check(jwt: Jwt, action: String, plant: String, sector: String? = null): String {
        val grant = scope(jwt,action,plant)
        if (sector==null && !grant.unrestricted || sector!=null && !grant.allows(sector)) deny(jwt,action,"$plant/${sector.orEmpty()}")
        return grant.groupId
    }
    /** Identifies the author after validating the same record scope as the mutation. */
    @Transactional(readOnly=true)
    fun actorName(jwt: Jwt, action: String, plant: String, sector: String? = null): String {
        check(jwt,action,plant,sector)
        return db.queryForObject("select name from account where issuer=? and subject=? and active",String::class.java,jwt.issuer.toString(),jwt.subject)!!
    }
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun context(jwt: Jwt): WorkContext {
        val id = policies.account(jwt.issuer.toString(),jwt.subject) ?: deny(jwt,"context.read","login")
        val units = db.query("""select p.id,p.name,g.name as group_name,coalesce(c.time_zone,'America/Sao_Paulo') as zone
            from plant p join business_group g on g.id=p.group_id left join plant_calendar c on c.plant_id=p.id
            join account a on a.group_id=p.group_id and a.active and a.id=?
            where exists(select 1 from effective_role r where r.plant_id=p.id and r.account_id=a.id)
              or exists(select 1 from user_policy u where u.plant_id=p.id and u.account_id=a.id)
            order by p.name,p.id""", { row, _ ->
            val plant = row.getString("id")
            val person = policies.load(id,plant)!!
            val actions = if(person.managed) person.advertised() else db.queryForList("""select distinct action from effective_action
                where account_id=? and plant_id=? and (sector_id is null or action not in (select action from operational_action))
                and action<>'access.operations' and action not like 'admin.%'
                order by action""", String::class.java,id,plant) + (if(person.administrator) listOf("access.operations","admin.open") else emptyList())
            val teamScope=person.scope("team.open")
            WorkUnit(plant,row.getString("name"),row.getString("group_name"),actions,person.sectors.filter { teamScope.allows(it.id) },row.getString("zone"),person.managed,policies.accessRevision(plant,person))
        },id)
        return WorkContext(id,units)
    }
}
data class Sector(val id: String, val name: String)
data class WorkUnit(val id: String,val name: String,val groupName: String,val actions: List<String?>,val sectors: List<Sector>,val timeZone:String,val managed:Boolean,val accessRevision:String)
data class WorkContext(val accountId: UUID,val units: List<WorkUnit>)
data class TeamMember(val id: UUID, val name: String, val role: String?)

@RestController
@RequestMapping("/api")
class Accounts(private val access: Access, private val db: JdbcTemplate) {
    @GetMapping("/me/context")
    fun context(@AuthenticationPrincipal jwt: Jwt) = access.context(jwt)

    @erp.ScopedProjection
    @GetMapping("/units/{plant}/sectors/{sector}/team")
    fun team(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable sector: String): List<TeamMember> {
        access.check(jwt, "team.read", plant, sector)
        if (!access.scope(jwt,"team.open",plant).allowsField("team.data.people",sector)) return emptyList()
        return db.query("""
            select a.id, a.name, group_concat(r.name order by r.name separator ' · ') as role
            from (select old.plant_id,old.sector_id,old.account_id from team_member old
                where not exists(select 1 from user_policy p where p.account_id=old.account_id and p.plant_id=old.plant_id)
                union select m.plant_id,t.sector_id,m.account_id from access_team_member m join access_team t on t.id=m.team_id) m
            join account a on a.id=m.account_id
            left join assignment b on b.account_id=m.account_id
                and b.plant_id=m.plant_id and b.sector_id=m.sector_id
            left join job_role r on r.id=b.role_id
            where m.plant_id=? and m.sector_id=? and a.active
            group by a.id,a.name order by a.name,a.id
        """, { row, _ -> TeamMember(row.getObject("id", UUID::class.java), row.getString("name"), row.getString("role")) },
            plant,sector)
    }
}
