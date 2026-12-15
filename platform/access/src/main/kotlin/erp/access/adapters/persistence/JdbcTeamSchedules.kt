package erp.access.adapters.persistence

import erp.access.application.TeamScheduleRepository
import erp.access.domain.AdminTeam
import erp.access.domain.SectorSchedule
import erp.access.domain.Shift
import erp.access.domain.TeamSchedule
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

private val shifts = object : TypeReference<List<Shift>>() {}
private const val COLUMNS = "select s.team_id,s.sector_id,s.since,s.stations,s.shifts from team_schedule s where s.plant_id=?"

@Repository
class JdbcTeamSchedules(private val db: JdbcTemplate, private val json: ObjectMapper) : TeamScheduleRepository {
    /** As [teams] da fábrica, ou só a [team], com o último horário gravado de cada uma. */
    fun attach(plant: PlantId, team: UUID?, teams: List<AdminTeam>): List<AdminTeam> {
        val current = current(plant, team)
        return teams.map { it.copy(schedule = current[it.id]) }
    }

    private fun current(plant: PlantId, team: UUID?): Map<UUID, TeamSchedule> {
        val only = if (team == null) "" else " and s.team_id=?"
        return db.query(
            "$COLUMNS$only and s.since=(select max(l.since) from team_schedule l where l.team_id=s.team_id)",
            { row, _ -> schedule(row) },
            *listOfNotNull<Any>(plant.value, team).toTypedArray(),
        ).associate { it.team to it.schedule }
    }

    override fun startedUntil(plant: PlantId, until: LocalDate): List<SectorSchedule> =
        db.query("$COLUMNS and s.since<=? order by s.team_id,s.since", { row, _ -> schedule(row) }, plant.value, until)

    override fun replace(plant: PlantId, schedules: List<SectorSchedule>) {
        val first = schedules.first()
        db.update("delete from team_schedule where plant_id=? and team_id=? and since>=?", plant.value, first.team, first.schedule.since)
        db.batchUpdate(
            "insert into team_schedule(plant_id,team_id,since,sector_id,stations,shifts) values(?,?,?,?,?,?)",
            schedules.map { (team, sector, schedule) ->
                arrayOf<Any>(plant.value, team, schedule.since, sector, schedule.stations, json.writeValueAsString(schedule.shifts))
            },
        )
    }

    private fun schedule(row: ResultSet) = SectorSchedule(
        row.getObject("team_id", UUID::class.java),
        row.getString("sector_id"),
        TeamSchedule(
            row.getObject("since", LocalDate::class.java),
            row.getInt("stations"),
            json.readValue(row.getString("shifts"), shifts),
        ),
    )
}
