package erp.access.adapters.persistence

import erp.access.domain.Authority
import erp.access.domain.Decision
import erp.access.domain.PersonRule
import erp.access.domain.RevisionFacts
import erp.access.domain.Sector
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.ResultSet
import java.util.UUID

/*
 * A autoridade de uma conta em várias fábricas de uma vez: cada leitura roda uma só vez para todas elas, e só quando vale
 * para alguma (a política gerenciada lê regras e direitos; a legada, o papel e as ações). A montagem ignora o que não vale
 * para cada fábrica; ler todas mantém o mesmo `in` em todas as leituras do lote. Com uma fábrica, são as mesmas consultas
 * de antes. As fábricas de uma conta são as do seu grupo, poucas: o `in` não precisa de lotes.
 */

/** As leituras de cada fábrica, pelo id da fábrica. */
private class Reads(
    val managed: Map<String, Boolean>,
    val legacyAdministrators: Set<String>,
    val sectors: Map<String, List<Sector>>,
    val personal: Map<String, List<PersonRule>>,
    val inherited: Map<String, List<Pair<String, String>>>,
    val old: Map<String, List<Pair<String, String?>>>,
    val unitWide: Map<String, List<String>>,
) {
    fun authority(account: UUID, plant: PlantId, group: String): Authority {
        val administrator = managed[plant.value]
        return if (administrator == null) legacy(account, plant.value, group) else managed(account, plant.value, group, administrator)
    }

    private fun legacy(account: UUID, id: String, group: String) = Authority(
        account,
        GroupId(group),
        false,
        id in legacyAdministrators,
        sectors[id].orEmpty(),
        emptyList(),
        emptySet(),
        old[id].orEmpty().toSet(),
    )

    private fun managed(account: UUID, id: String, group: String, administrator: Boolean) = Authority(
        account,
        GroupId(group),
        true,
        administrator,
        sectors[id].orEmpty(),
        personal[id].orEmpty(),
        inherited[id].orEmpty().toSet(),
        emptySet(),
        unitWide[id].orEmpty().toSet(),
    )
}

private fun marks(plants: Collection<String>) = plants.joinToString(",") { "?" }

/**
 * As linhas de [sql] (com a conta no primeiro `?` e as [plants] em `(:plants)`), com a fábrica na primeira coluna, por
 * fábrica e na ordem do `order by`; nenhuma leitura sem fábrica.
 */
private fun <T> JdbcTemplate.byPlant(
    sql: String,
    account: UUID,
    plants: Collection<String>,
    value: (ResultSet) -> T,
): Map<String, List<T>> = if (plants.isEmpty()) {
    emptyMap()
} else {
    query(sql.replace(":plants", marks(plants)), { row, _ -> row.getString(1) to value(row) }, account, *plants.toTypedArray())
        .groupBy({ it.first }, { it.second })
}

/** O grupo da conta ativa em cada uma das [plants] que pertence a ele. */
private fun JdbcTemplate.groups(account: UUID, plants: Collection<String>): Map<String, String> = byPlant(
    "select p.id,a.group_id from account a join plant p on p.group_id=a.group_id where a.id=? and a.active and p.id in (:plants)",
    account,
    plants,
) { it.getString(2) }.mapValues { it.value.first() }

private fun JdbcTemplate.sectorsOf(plants: Collection<String>): Map<String, List<Sector>> = query(
    "select plant_id,id,name,production_step from sector where plant_id in (${marks(plants)}) order by name,id",
    { row, _ -> row.getString(1) to Sector(row.getString(2), row.getString(3), row.getBoolean(4)) },
    *plants.toTypedArray(),
).groupBy({ it.first }, { it.second })

/** Direitos herdados das equipes e do perfil setorial, cada um com o setor da equipe. */
private fun JdbcTemplate.inheritedRights(account: UUID, plants: Collection<String>): Map<String, List<Pair<String, String>>> =
    if (plants.isEmpty()) {
        emptyMap()
    } else {
        query(
            """select m.plant_id,rt.permission_key,t.sector_id from access_team_member m
                join access_team t on t.id=m.team_id and t.plant_id=m.plant_id join access_team_right rt on rt.team_id=t.id
                where m.account_id=? and m.plant_id in (${marks(plants)})
                union select u.plant_id,r.permission_key,t.sector_id from user_policy u
                join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id and f.scope='sectors'
                join access_profile_right r on r.profile_id=f.id
                join access_team_member m on m.plant_id=u.plant_id and m.account_id=u.account_id
                join access_team t on t.id=m.team_id and t.plant_id=m.plant_id
                where u.account_id=? and u.plant_id in (${marks(plants)})""",
            { row, _ -> row.getString(1) to (row.getString(2) to row.getString(3)) },
            account,
            *plants.toTypedArray(),
            account,
            *plants.toTypedArray(),
        ).groupBy({ it.first }, { it.second })
    }

/** A autoridade da conta ativa em cada uma das [plants] do seu grupo; [knownSectors] dispensa ler os setores. */
internal fun JdbcTemplate.authorities(account: UUID, plants: Collection<PlantId>, knownSectors: List<Sector>?): Map<PlantId, Authority> {
    val groups = groups(account, plants.map { it.value })
    if (groups.isEmpty()) return emptyMap()
    val managed = byPlant(
        "select plant_id,administrator from user_policy where account_id=? and plant_id in (:plants)",
        account,
        groups.keys,
    ) {
        it.getBoolean(2)
    }.mapValues { it.value.first() }
    val anyManaged = groups.keys.takeIf { managed.isNotEmpty() }.orEmpty()
    val anyLegacy = groups.keys.takeIf { managed.size < groups.size }.orEmpty()
    val reads = Reads(
        managed,
        byPlant(
            "select distinct plant_id from effective_role where account_id=? and role_id='admin' and sector_id is null and plant_id in (:plants)",
            account,
            anyLegacy,
        ) { it.getString(1) }.keys,
        if (knownSectors == null) sectorsOf(groups.keys) else groups.keys.associateWith { knownSectors },
        byPlant(
            """select plant_id,permission_key,sector_id,decision from person_rule where account_id=? and plant_id in (:plants)
                order by permission_key,sector_scope""",
            account,
            anyManaged,
        ) { PersonRule(it.getString(2), it.getString(3), stored<Decision>(it.getString(4))) },
        inheritedRights(account, anyManaged),
        byPlant(
            "select distinct plant_id,action,sector_id from effective_action where account_id=? and plant_id in (:plants)",
            account,
            anyLegacy,
        ) {
            it.getString(2) to it.getString(3)
        },
        byPlant(
            """select u.plant_id,r.permission_key from user_policy u
                join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id and f.scope='unit'
                join access_profile_right r on r.profile_id=f.id where u.account_id=? and u.plant_id in (:plants)""",
            account,
            anyManaged,
        ) { it.getString(2) },
    )
    return groups.entries.associate { (id, group) -> PlantId(id) to reads.authority(account, PlantId(id), group) }
}

/** Equipes (com setor, revisão e direitos) das contas gerenciadas, ou setores da escala legada, por fábrica. */
internal fun JdbcTemplate.memberships(authorities: Map<PlantId, Authority>): Map<PlantId, RevisionFacts> {
    val account = authorities.values.firstOrNull()?.accountId ?: return emptyMap()
    val (managed, legacy) = authorities.keys.map { it.value }.partition { authorities.getValue(PlantId(it)).managed }
    val teams = byPlant(
        """select m.plant_id,t.id,t.sector_id,t.revision,r.permission_key
            from access_team_member m join access_team t on t.id=m.team_id
            left join access_team_right r on r.team_id=t.id where m.account_id=? and m.plant_id in (:plants)
            order by t.id,r.permission_key""",
        account,
        managed,
    ) { listOf(it.getString(2), it.getString(3), it.getInt(4), it.getString(5)) }
    val profiles = byPlant(
        """select u.plant_id,f.id,f.scope,f.revision,r.permission_key from user_policy u
            join access_profile f on f.plant_id=u.plant_id and f.id=u.profile_id
            left join access_profile_right r on r.profile_id=f.id where u.account_id=? and u.plant_id in (:plants)
            order by r.permission_key""",
        account,
        managed,
    ) { listOf("profile", it.getString(2), it.getString(3), it.getInt(4), it.getString(5)) }
    val scales =
        byPlant(
            "select plant_id,sector_id from team_member where account_id=? and plant_id in (:plants) order by sector_id",
            account,
            legacy,
        ) {
            it.getString(2)
        }
    return authorities.keys.associateWith { plant ->
        teams[plant.value].orEmpty() + profiles[plant.value].orEmpty() + scales[plant.value].orEmpty()
    }
}
