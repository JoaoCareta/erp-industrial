package erp.access

import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service

/** One action on records in a plant; protected values use the same record sector as the row. */
class RecordScope internal constructor(
    val groupId: String, val unrestricted: Boolean, val sectors: Set<String>, val legacy: Boolean,
    private val fieldPermission: (String,String?) -> Boolean
) {
    fun allows(sector: String): Boolean = unrestricted || sector in sectors
    fun allowsField(field: String, sector: String? = null): Boolean =
        (if(sector==null) unrestricted else allows(sector)) && fieldPermission(field,sector)
}

internal data class Authority(
    val accountId: UUID, val groupId: String, val managed: Boolean, val administrator: Boolean,
    val sectors: List<Sector>, val personal: List<PersonRule>, val inherited: Set<Pair<String,String>>,
    val old: Set<Pair<String,String?>>
) {
    private fun base(key: String, sector: String?): Boolean {
        if (administrator) return true
        if (key.startsWith("admin.")) return false
        if (!managed) {
            val action = PermissionCatalog.legacy(key)
            return action to null in old || action to sector in old
        }
        val local = personal.find { it.key == key && it.sectorId == sector }
        val all = personal.find { it.key == key && it.sectorId == null }
        return (local ?: all)?.let { it.decision == "allow" } ?: (sector != null && key to sector in inherited)
    }
    private fun permitted(key: String, sector: String?): Boolean {
        val open = key.substringBefore('.') + ".open"
        return base(key,sector) && (!managed || key==open || base(open,sector))
    }
    private fun everywhere(key: String) = permitted(key,null) && sectors.all { permitted(key,it.id) }
    fun scope(action: String): RecordScope {
        val key = PermissionCatalog.canonical(action)
        val everywhere = key in PermissionCatalog.keys && everywhere(key)
        val allowed = if (key in PermissionCatalog.keys) sectors.filter { permitted(key,it.id) }.map { it.id }.toSet() else emptySet()
        return RecordScope(groupId,everywhere,allowed,!managed) { field,sector ->
            field in PermissionCatalog.keys && field.startsWith(key.substringBefore('.')+".data.") &&
                (if(sector==null) everywhere(field) else permitted(field,sector))
        }
    }
    /** Legacy rules are materialized on first edit so moving a person to managed access preserves the existing scope. */
    fun editableRules(): List<PersonRule> {
        if (managed) return personal
        if (administrator) return emptyList()
        return PermissionCatalog.keys.filterNot { it.startsWith("admin.") }.flatMap { key ->
            old.filter { it.first == PermissionCatalog.legacy(key) }.map { PersonRule(key,it.second,"allow") }
        }
    }
    fun advertised(): List<String> {
        val visible = PermissionCatalog.modules.flatMap { it.actions }.map { it.key }.filter { key ->
            val grant = scope(key); grant.unrestricted || grant.sectors.isNotEmpty()
        }
        val result = visible.toMutableSet()
        for (key in visible) result.add(PermissionCatalog.legacy(key))
        val management = scope("dashboard.data.management")
        if (management.unrestricted || management.sectors.isNotEmpty()) result.add("dashboard.management")
        for (module in PermissionCatalog.modules) {
            val reading = scope(module.id + ".open")
            if (!reading.unrestricted) continue
            result.add(module.id + ".unit")
            // These commands return full unit records and pass through UnitProjectionGuard.
            if (module.id in setOf("sales","purchases","stock","outsourcing","costs") && module.fields.all { reading.allowsField(it.key) }) {
                if (scope(module.id + ".write").unrestricted) result.add(module.id + ".write.unit")
                if (module.id=="sales" && scope("stock.write").unrestricted) result.add("sales.stock.unit")
            }
            if (module.id=="costs" && scope("costs.simulate").unrestricted) result.add("costs.simulate.unit")
        }
        val dashboard = scope("dashboard.open")
        if (dashboard.unrestricted) {
            for (field in listOf("dashboard.data.prices","dashboard.data.costs","dashboard.data.management")) {
                if (dashboard.allowsField(field)) result.add(field)
            }
        }
        val orderCosts = scope("orders.data.costs")
        if (orderCosts.unrestricted || orderCosts.sectors.isNotEmpty()) result.add("orders.data.costs")
        return result.sorted()
    }
    fun summary(): List<EffectiveModule> = PermissionCatalog.modules.map { m ->
        val scope = scope(m.id+".open")
        val scopeLabel = if(scope.unrestricted) "Toda a unidade" else sectors.filter { it.id in scope.sectors }.joinToString(", ") { it.name }
        val actions = m.actions.filter { action -> val grant=scope(action.key); grant.unrestricted || grant.sectors.isNotEmpty() }
        EffectiveModule(m.id,actions.joinToString(", ") { it.label }.ifBlank { "Sem acesso" },scopeLabel)
    }
}

@Service
class PlantPolicies(private val db: JdbcTemplate, private val json: tools.jackson.databind.ObjectMapper) {
    /** Hash structured, ordered inputs so cached views can distinguish edits even when their visible menu is unchanged. */
    internal fun accessRevision(plant:String, person:Authority):String {
        val memberships = if(person.managed) db.query("""select t.id,t.sector_id,t.revision,r.permission_key
            from access_team_member m join access_team t on t.id=m.team_id
            left join access_team_right r on r.team_id=t.id where m.plant_id=? and m.account_id=?
            order by t.id,r.permission_key""",{row,_ -> listOf(row.getString(1),row.getString(2),row.getInt(3),row.getString(4))},plant,person.accountId)
        else db.queryForList("select sector_id from team_member where plant_id=? and account_id=? order by sector_id",
            String::class.java,plant,person.accountId)
        val legacy = person.old.sortedWith(compareBy({it.first},{it.second})).map { listOf(it.first,it.second) }
        val snapshot = listOf(plant,person.accountId,person.managed,person.administrator,
            person.sectors.map { listOf(it.id,it.name) }, person.personal.map { listOf(it.key,it.sectorId,it.decision) },memberships,legacy)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(snapshot))
        return java.util.HexFormat.of().formatHex(digest)
    }

    // Accounts can be attached through legacy assignments, an operator roster, or the new policy.
    internal val association = """select plant_id,account_id from effective_role union
        select plant_id,account_id from team_member union select plant_id,account_id from user_policy"""
    internal fun present(id: UUID, plant: String) = db.queryForObject("""select count(*) from account a join plant p on p.group_id=a.group_id
        where a.id=? and p.id=? and a.active and exists(select 1 from ($association) x where x.account_id=a.id and x.plant_id=p.id)""",
        Int::class.java,id,plant)!!>0
    internal fun sectors(plant: String) = db.query("select id,name from sector where plant_id=? order by name,id",
        {r,_->Sector(r.getString(1),r.getString(2))},plant)
    internal fun account(issuer: String, subject: String) = db.queryForList(
        "select id from account where issuer=? and subject=? and active",UUID::class.java,issuer,subject).firstOrNull()
    internal fun load(id: UUID, plant: String, knownSectors: List<Sector>? = null): Authority? {
        val group = db.queryForList("""select a.group_id from account a join plant p on p.group_id=a.group_id
            where p.id=? and a.id=? and a.active""",String::class.java,plant,id).firstOrNull() ?: return null
        val managed = db.query("select administrator from user_policy where plant_id=? and account_id=?",
            {r,_->r.getBoolean(1)},plant,id).firstOrNull()
        val admin = managed ?: db.queryForObject("""select count(*) from effective_role where account_id=? and plant_id=?
            and role_id='admin' and sector_id is null""",Int::class.java,id,plant)!!.let { it>0 }
        val rules = if(managed==null) emptyList() else db.query("""select permission_key,sector_id,decision from person_rule
            where plant_id=? and account_id=? order by permission_key,sector_scope""",{r,_->PersonRule(r.getString(1),r.getString(2),r.getString(3))},plant,id)
        val inherited = if(managed==null) emptySet() else db.query("""select distinct rt.permission_key,t.sector_id from access_team_member m
            join access_team t on t.id=m.team_id and t.plant_id=m.plant_id join access_team_right rt on rt.team_id=t.id
            where m.plant_id=? and m.account_id=?""",{r,_->r.getString(1) to r.getString(2)},plant,id).toSet()
        val old = if(managed!=null) emptySet() else db.query("select distinct action,sector_id from effective_action where plant_id=? and account_id=?",
            {r,_->r.getString(1) to r.getString(2)},plant,id).toSet()
        return Authority(id,group,managed!=null,admin,knownSectors ?: sectors(plant),rules,inherited,old)
    }
}
