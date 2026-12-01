package erp.access

import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException

class PersonInput(val name:String, val login:String?=null, val administrator:Boolean=false, val teamIds:Set<UUID> = emptySet(),
    val rules:List<PersonRule> = emptyList(), val revision:Int?=null, val id:UUID?=null, val temporaryPassword:String?=null)
data class AdminPerson(val id:UUID, val name:String, val login:String, val administrator:Boolean, val revision:Int,
    val teamIds:Set<UUID>, val rules:List<PersonRule>, val effective:List<EffectiveModule>)
data class TeamInput(val name:String, val sectorId:String, val rights:Set<String> = emptySet(), val memberIds:Set<UUID> = emptySet(),
    val revision:Int?=null, val id:UUID?=null)
data class AdminTeam(val id:UUID, val name:String, val sectorId:String, val rights:Set<String>, val memberIds:Set<UUID>, val revision:Int)
data class DirectoryView(val capabilities:List<String>,val people:List<AdminPerson>,val teams:List<AdminTeam>,val sectors:List<Sector>,val modules:List<PermissionModule>)
data class RevisionInput(val revision:Int)
private fun missing(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND)
private fun conflict(): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT,"O cadastro foi alterado. Atualize a ficha.")
private fun requireRevision(actual:Int, expected:Int?) { if(actual!=expected) conflict() }

@RestController
@RequestMapping("/api/units/{plant}/user-administration")
class UserAdministration(private val db:JdbcTemplate, private val access:Access, private val policies:PlantPolicies,
    private val identity:DirectoryIdentity, private val audit:Audit) {

    /** All writers in the group take this lock, including before updating a shared account name or retiring a login. */
    private fun lockedGroup(jwt:Jwt,plant:String):String {
        val group=db.queryForList("select id from business_group where id=(select group_id from plant where id=?) for update",
            String::class.java,plant).firstOrNull() ?: missing()
        access.requireAdmin(jwt,plant)
        return group
    }
    private fun validateKey(key:String) { require(key in PermissionCatalog.keys && !key.startsWith("admin.")) { "Permissão inválida" } }
    private fun validateRules(plant:String,rules:List<PersonRule>) {
        val sectors=policies.sectors(plant).map { it.id }.toSet()
        require(rules.map { it.key to it.sectorId }.distinct().size==rules.size) { "Regra repetida" }
        for(rule in rules) {
            validateKey(rule.key)
            require(rule.decision in setOf("allow","deny") && (rule.sectorId==null || rule.sectorId in sectors)) { "Decisão ou setor inválido" }
        }
    }
    private fun sectorTeam(plant:String,id:UUID):AdminTeam {
        val rights=db.queryForList("""select r.permission_key from access_team_right r join access_team t on t.id=r.team_id
            where t.plant_id=? and t.id=? order by r.permission_key""",String::class.java,plant,id).filterNotNull().toSet()
        val members=db.queryForList("select account_id from access_team_member where plant_id=? and team_id=? order by account_id",
            UUID::class.java,plant,id).filterNotNull().toSet()
        return db.query("select name,sector_id,revision from access_team where plant_id=? and id=?",
            {r,_->AdminTeam(id,r.getString(1),r.getString(2),rights,members,r.getInt(3))},plant,id).firstOrNull() ?: missing()
    }
    /** A legacy plant shares the newest known revision until its first local policy is saved. Identity edits advance all policies. */
    private fun person(plant:String,id:UUID,sectors:List<Sector>?=null):AdminPerson {
        if(!policies.present(id,plant)) missing()
        val policy=policies.load(id,plant,sectors) ?: missing()
        val teams=db.queryForList("select team_id from access_team_member where plant_id=? and account_id=? order by team_id",UUID::class.java,plant,id)
            .filterNotNull().toSet()
        return db.query("""select a.name,a.directory_login,
            coalesce(p.revision,(select max(u.revision) from user_policy u where u.account_id=a.id),0)
            from account a left join user_policy p
            on p.account_id=a.id and p.plant_id=? where a.id=? and a.active""",
            {r,_->AdminPerson(id,r.getString(1),r.getString(2).orEmpty(),policy.administrator,r.getInt(3),teams,policy.editableRules(),policy.summary())},plant,id).single()
    }

    @GetMapping @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    fun view(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):DirectoryView {
        val group=access.requireAdmin(jwt,plant)
        val sectors=policies.sectors(plant)
        val people=db.queryForList("""select a.id from account a where a.active and a.group_id=? and exists(
            select 1 from (${policies.association}) x where x.plant_id=? and x.account_id=a.id) order by a.name,a.id""",
            UUID::class.java,group,plant).filterNotNull().map { person(plant,it,sectors) }
        val teams=db.queryForList("select id from access_team where plant_id=? order by name,id",UUID::class.java,plant).filterNotNull().map { sectorTeam(plant,it) }
        return DirectoryView(PermissionCatalog.capabilities,people,teams,sectors,PermissionCatalog.modules)
    }

    private fun writeRules(plant:String,id:UUID,rules:List<PersonRule>) {
        db.update("delete from person_rule where plant_id=? and account_id=?",plant,id)
        for(rule in rules) db.update("insert into person_rule(plant_id,account_id,permission_key,sector_id,decision) values(?,?,?,?,?)",
            plant,id,rule.key,rule.sectorId,rule.decision)
    }
    private fun hasPolicy(plant:String,id:UUID) = db.queryForObject(
        "select count(*) from user_policy where plant_id=? and account_id=?",Int::class.java,plant,id)!! > 0

    private fun createPolicyForMembership(plant:String,id:UUID,legacy:AdminPerson) {
        db.update("insert into user_policy(plant_id,account_id,administrator,revision) values(?,?,?,?)",
            plant,id,legacy.administrator,legacy.revision)
        writeRules(plant,id,legacy.rules)
    }
    private fun setTeams(plant:String,id:UUID,before:Set<UUID>,after:Set<UUID>) {
        for(team in before-after) db.update("delete from access_team_member where plant_id=? and team_id=? and account_id=?",plant,team,id)
        for(team in after-before) db.update("insert into access_team_member(plant_id,team_id,account_id) values(?,?,?)",plant,team,id)
        for(team in (before-after)+(after-before)) db.update("update access_team set revision=revision+1 where plant_id=? and id=?",plant,team)
    }
    private fun ensureAdminEverywhere(jwt:Jwt,id:UUID) {
        val units=db.queryForList("select distinct plant_id from (${policies.association}) x where account_id=?",String::class.java,id)
        for(unit in units.filterNotNull()) access.requireAdmin(jwt,unit)
    }
    private fun boundIdentity(id:UUID) = db.query("select issuer,subject from account where id=?",{r,_->r.getString(1) to r.getString(2)},id).single()
    private fun checkLogin(issuer:String,login:String,id:UUID) {
        if(db.queryForObject("select count(*) from account where issuer=? and lower(directory_login)=lower(?) and id<>?",Int::class.java,issuer,login,id)!!>0)
            throw ResponseStatusException(HttpStatus.CONFLICT,"Login já cadastrado")
    }
    private fun log(jwt:Jwt,action:String,plant:String,id:UUID) = audit.record(jwt.subject,action,"$plant/$id","allowed","Administração do ERP")

    private fun logRules(jwt:Jwt,plant:String,id:UUID,before:List<PersonRule>,after:List<PersonRule>) {
        val previous=before.associate { (it.key to it.sectorId) to it.decision }
        val next=after.associate { (it.key to it.sectorId) to it.decision }
        for (scope in previous.keys + next.keys) {
            if (previous[scope] != next[scope]) audit.record(jwt.subject,"access.rule","$plant/$id/${scope.first}/${scope.second ?: "*"}",
                "allowed","${previous[scope] ?: "inherit"} → ${next[scope] ?: "inherit"}")
        }
    }

    @PostMapping("/people") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun createPerson(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@RequestBody input:PersonInput):AdminPerson =
        savePerson(jwt,plant,input.id ?: UUID.randomUUID(),input,true)
    @PutMapping("/people/{id}") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun updatePerson(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,@RequestBody input:PersonInput):AdminPerson =
        savePerson(jwt,plant,id,input,false)
    /** Flushes the local changes and audit before editing the directory, so a rejected directory update rolls the transaction back. */
    private fun savePerson(jwt:Jwt,plant:String,id:UUID,input:PersonInput,create:Boolean):AdminPerson {
        val group=lockedGroup(jwt,plant)
        val name=input.name.trim()
        val login=input.login?.trim().orEmpty()
        val password=input.temporaryPassword
        require(password==null || password.length in 12..128) { "Use de 12 a 128 caracteres na senha temporária" }
        require(name.length in 1..128 && login.length<=128 && login.none { it.isWhitespace() || it.isISOControl() }) { "Nome ou login inválido" }
        validateRules(plant,input.rules)
        for(team in input.teamIds) sectorTeam(plant,team)
        val existing=if(policies.present(id,plant)) person(plant,id) else null
        var updateDirectory: (() -> Unit)? = null
        if(create) {
            require(login.isNotEmpty() && password!=null) { "Informe um login e uma senha temporária entre 12 e 128 caracteres" }
            if(existing!=null) {
                if(existing.revision==1 && hasPolicy(plant,id) && existing.name==name && existing.login==login && existing.teamIds==input.teamIds &&
                    existing.administrator==input.administrator && existing.rules.toSet()==input.rules.toSet()) return existing
                conflict()
            }
            if(db.queryForObject("select count(*) from account where id=?",Int::class.java,id)!!>0) conflict()
            val issuer=jwt.issuer.toString()
            checkLogin(issuer,login,id)
            val subject=identity.provision(issuer,id,login,name,password)
            db.update("insert into account(id,group_id,issuer,subject,name,directory_login) values(?,?,?,?,?,?)",id,group,issuer,subject,name,login)
            db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,?)",plant,id,input.administrator)
        } else {
            val prior=existing ?: missing()
            requireRevision(prior.revision,input.revision)
            val editedLogin = if (input.login == null) prior.login else login
            require(editedLogin.isNotEmpty() || prior.login.isEmpty()) { "Informe o login do usuário" }
            val newLogin = editedLogin.takeIf { it != prior.login }
            val newName = name.takeIf { it != prior.name }
            if (newLogin != null || newName != null || password != null) {
                ensureAdminEverywhere(jwt,id)
                val (issuer,subject)=boundIdentity(id)
                if (newLogin != null) checkLogin(issuer,newLogin,id)
                if (newName != null || newLogin != null) {
                    db.update("update account set name=?,directory_login=? where id=?",name,editedLogin.ifEmpty { null },id)
                }
                db.update("update user_policy set revision=revision+1 where account_id=? and plant_id<>?",id,plant)
                if (password != null) log(jwt,"account.password.reset",plant,id)
                updateDirectory = { identity.update(issuer,subject,newLogin,newName,password) }
            }
            db.update("""insert into user_policy(plant_id,account_id,administrator,revision) values(?,?,?,?)
                on duplicate key update administrator=values(administrator),revision=values(revision)""",
                plant,id,input.administrator,prior.revision+1)
        }
        setTeams(plant,id,existing?.teamIds.orEmpty(),input.teamIds)
        writeRules(plant,id,input.rules)
        logRules(jwt,plant,id,existing?.rules.orEmpty(),input.rules)
        log(jwt,if(create) "account.create" else "account.update",plant,id)
        if(input.administrator!=(existing?.administrator ?: false)) log(jwt,if(input.administrator) "admin.grant" else "admin.revoke",plant,id)
        val saved = person(plant,id)
        updateDirectory?.invoke()
        return saved
    }

    @DeleteMapping("/people/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional(isolation=Isolation.READ_COMMITTED)
    fun deletePerson(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,@RequestBody input:RevisionInput) {
        lockedGroup(jwt,plant)
        val prior=person(plant,id)
        requireRevision(prior.revision,input.revision)
        ensureAdminEverywhere(jwt,id)
        val (issuer,subject)=boundIdentity(id)
        db.update("""update access_team t set revision=revision+1 where exists(select 1 from access_team_member m where m.team_id=t.id and m.account_id=?)""",id)
        db.update("delete from user_policy where account_id=?",id)
        db.update("update account set active=false,removed_at=utc_timestamp(6) where id=?",id)
        log(jwt,"account.remove",plant,id)
        identity.disable(issuer,subject)
    }

    @PostMapping("/teams") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun createTeam(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@RequestBody input:TeamInput):AdminTeam =
        saveTeam(jwt,plant,input.id ?: UUID.randomUUID(),input,true)
    @PutMapping("/teams/{id}") @Transactional(isolation=Isolation.READ_COMMITTED)
    fun updateTeam(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,@RequestBody input:TeamInput):AdminTeam =
        saveTeam(jwt,plant,id,input,false)
    private fun saveTeam(jwt:Jwt,plant:String,id:UUID,input:TeamInput,create:Boolean):AdminTeam {
        lockedGroup(jwt,plant)
        val name=input.name.trim()
        require(name.length in 1..128 && policies.sectors(plant).any { it.id==input.sectorId }) { "Nome ou setor inválido" }
        input.rights.forEach(::validateKey)
        val existing=if(db.queryForObject("select count(*) from access_team where plant_id=? and id=?",Int::class.java,plant,id)!!>0) sectorTeam(plant,id) else null
        if(create && existing!=null) {
            if(existing.revision==1 && existing.name==name && existing.sectorId==input.sectorId && existing.rights==input.rights && existing.memberIds==input.memberIds) return existing
            conflict()
        }
        val members=input.memberIds.associateWith { person(plant,it) }
        if(create) db.update("insert into access_team(id,plant_id,sector_id,name) values(?,?,?,?)",id,plant,input.sectorId,name)
        else {
            requireRevision(existing?.revision ?: missing(),input.revision)
            db.update("update access_team set name=?,sector_id=?,revision=revision+1 where plant_id=? and id=?",name,input.sectorId,plant,id)
        }
        db.update("delete from access_team_right where team_id=?",id)
        for(key in input.rights) db.update("insert into access_team_right(team_id,permission_key) values(?,?)",id,key)
        val before=existing?.memberIds.orEmpty()
        for(personId in before-input.memberIds) db.update("delete from access_team_member where plant_id=? and team_id=? and account_id=?",plant,id,personId)
        for(personId in input.memberIds-before) {
            val legacy=members.getValue(personId)
            if(!hasPolicy(plant,personId)) createPolicyForMembership(plant,personId,legacy)
            db.update("insert into access_team_member(plant_id,team_id,account_id) values(?,?,?)",plant,id,personId)
        }
        for(personId in (before-input.memberIds)+(input.memberIds-before)) {
            db.update("update user_policy set revision=revision+1 where plant_id=? and account_id=?",plant,personId)
        }
        logRules(jwt,plant,id,existing?.rights.orEmpty().map { PersonRule(it,existing?.sectorId,"allow") },
            input.rights.map { PersonRule(it,input.sectorId,"allow") })
        log(jwt,if(create) "team.create" else "team.update",plant,id)
        return sectorTeam(plant,id)
    }

    @DeleteMapping("/teams/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional(isolation=Isolation.READ_COMMITTED)
    fun deleteTeam(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable id:UUID,@RequestBody input:RevisionInput) {
        lockedGroup(jwt,plant)
        requireRevision(sectorTeam(plant,id).revision,input.revision)
        db.update("""update user_policy p set revision=revision+1 where p.plant_id=? and exists(
            select 1 from access_team_member m where m.account_id=p.account_id and m.team_id=?)""",plant,id)
        db.update("delete from access_team where plant_id=? and id=?",plant,id)
        log(jwt,"team.remove",plant,id)
    }
}
