package erp.access.adapters.persistence

import erp.access.api.PlantSector
import erp.access.application.TeamRepository
import erp.access.domain.AdminProfile
import erp.access.domain.AdminTeam
import erp.access.domain.PersonRecord
import erp.access.domain.PersonRule
import erp.access.domain.ProfileInput
import erp.access.domain.Sector
import erp.access.domain.SectorUsage
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class JdbcTeams(private val db: JdbcTemplate, private val json: ObjectMapper, private val schedules: JdbcTeamSchedules) :
    TeamRepository {
    override fun teams(plant: PlantId): List<AdminTeam> = schedules.attach(plant, null, db.teams(plant, null))

    override fun team(plant: PlantId, id: UUID): AdminTeam? = schedules.attach(plant, id, db.teams(plant, id)).firstOrNull()

    override fun idTaken(id: UUID) = db.one("select count(*) from access_team where id=?", Int::class.java, id) > 0

    override fun addMember(plant: PlantId, team: UUID, account: UUID) {
        db.update("insert into access_team_member(plant_id,team_id,account_id) values(?,?,?)", plant.value, team, account)
    }

    override fun removeMember(plant: PlantId, team: UUID, account: UUID) {
        db.update("delete from access_team_member where plant_id=? and team_id=? and account_id=?", plant.value, team, account)
    }

    override fun advanceTeam(plant: PlantId, team: UUID) {
        db.update("update access_team set revision=revision+1 where plant_id=? and id=?", plant.value, team)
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
        db.update(
            """insert into removed_record(kind,plant_id,record_id,snapshot)
            select 'team',t.plant_id,t.id,json_object('name',t.name,'sector',t.sector_id,'revision',t.revision,
                'members',(select json_arrayagg(m.account_id) from access_team_member m where m.team_id=t.id),
                'rights',(select json_arrayagg(r.permission_key) from access_team_right r where r.team_id=t.id))
            from access_team t where t.plant_id=? and t.id=?""",
            plant.value,
            id,
        )
        db.update("delete from access_team where plant_id=? and id=?", plant.value, id)
    }

    override fun createSector(plant: PlantId, sector: Sector, key: UUID?) {
        db.update(
            "insert into sector(plant_id,id,name,production_step,request_key) values(?,?,?,?,?)",
            plant.value,
            sector.id,
            sector.name,
            sector.productionStep,
            key,
        )
    }

    override fun sectorKey(plant: PlantId, id: String): UUID? = db.queryForList(
        "select request_key from sector where plant_id=? and id=?",
        UUID::class.java,
        plant.value,
        id,
    ).singleOrNull()

    override fun updateSector(plant: PlantId, sector: PlantSector) {
        db.update(
            "update sector set production_step=?,parameters=? where plant_id=? and id=?",
            sector.productionStep,
            json.writeValueAsString(sector.parameters),
            plant.value,
            sector.id,
        )
    }

    override fun sectorUsage(plant: PlantId): Map<String, SectorUsage> = db.query(
        """select sector_id,sum(teams) teams,sum(people) people,sum(links) links from (
                select sector_id,count(*) teams,0 people,0 links from access_team where plant_id=? group by sector_id
                union all
                select sector_id,0,count(distinct account_id),0 from person_rule
                    where plant_id=? and sector_id is not null group by sector_id
                union all
                select sector_id,0,0,count(*) from (
                    select sector_id,account_id from team_member where plant_id=?
                    union
                    select sector_id,account_id from assignment where plant_id=? and sector_id is not null
                ) legacy group by sector_id
            ) used group by sector_id""",
        { row, _ -> row.getString("sector_id") to SectorUsage(row.getInt("teams"), row.getInt("people"), row.getInt("links")) },
        plant.value,
        plant.value,
        plant.value,
        plant.value,
    ).toMap()

    override fun removeSector(plant: PlantId, id: String) {
        db.update("delete from sector where plant_id=? and id=?", plant.value, id)
    }
}

/** As equipes da fábrica, ou só [id], com direitos e integrantes: três consultas, qualquer que seja o número de equipes. */
private fun JdbcTemplate.teams(plant: PlantId, id: UUID?): List<AdminTeam> {
    val only = if (id == null) "" else " and t.id=?"
    val keys = listOfNotNull<Any>(plant.value, id).toTypedArray()
    val teams = query(
        "select t.id,t.name,t.sector_id,t.revision from access_team t where t.plant_id=?$only order by t.name,t.id",
        { row, _ ->
            AdminTeam(row.getObject(1, UUID::class.java), row.getString(2), row.getString(3), emptySet(), emptySet(), row.getInt(4))
        },
        *keys,
    )
    if (teams.isEmpty()) return teams
    val rights = query(
        "select t.id,r.permission_key from access_team_right r join access_team t on t.id=r.team_id where t.plant_id=?$only order by r.permission_key",
        { row, _ -> row.getObject(1, UUID::class.java) to row.getString(2) },
        *keys,
    ).groupBy({ it.first }, { it.second })
    val members = query(
        """select t.id,m.account_id,a.name from access_team_member m join access_team t on t.id=m.team_id and t.plant_id=m.plant_id
            join account a on a.id=m.account_id where t.plant_id=?$only order by m.account_id""",
        { row, _ -> row.getObject(1, UUID::class.java) to (row.getObject(2, UUID::class.java) to row.getString(3)) },
        *keys,
    ).groupBy({ it.first }, { it.second })
    return teams.map { team ->
        val joined = members[team.id].orEmpty()
        team.copy(
            rights = rights[team.id].orEmpty().toSet(),
            memberIds = joined.map { it.first }.toSet(),
            memberNames = joined.map { it.second },
        )
    }
}
