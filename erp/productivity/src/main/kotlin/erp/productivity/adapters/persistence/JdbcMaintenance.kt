package erp.productivity.adapters.persistence

import erp.productivity.application.MaintenanceRepository
import erp.productivity.application.WorkRange
import erp.productivity.domain.Maintenance
import erp.productivity.domain.MaintenanceEntry
import erp.productivity.domain.RecordedMaintenance
import erp.productivity.domain.Stop
import erp.shared.adapters.persistence.authors
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.pageCursor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

/** As não estornadas de `machine_maintenance m`. */
private const val LIVE =
    "not exists(select 1 from machine_maintenance_reversal r where r.plant_id=m.plant_id and r.maintenance_id=m.id)"

private const val CURSOR_FIELDS = 2

@Repository
class JdbcMaintenance(private val db: JdbcTemplate) : MaintenanceRepository {
    override fun find(plant: PlantId, id: UUID): RecordedMaintenance? = db.query(
        """select m.*,k.name as machine,not $LIVE as reversed from machine_maintenance m
            join machine k on k.plant_id=m.plant_id and k.id=m.machine_id where m.plant_id=? and m.id=?""",
        { row, _ ->
            val done = Maintenance(
                row.getObject("id", UUID::class.java),
                row.getObject("machine_id", UUID::class.java),
                row.getObject("plan_id", UUID::class.java),
                row.getObject("event_date", LocalDate::class.java),
                row.getInt("stopped_minutes"),
                row.getString("note"),
            )
            RecordedMaintenance(done, row.getString("sector_id"), row.getString("machine"), row.getBoolean("reversed"))
        },
        plant.value,
        id,
    ).singleOrNull()

    override fun page(plant: PlantId, range: WorkRange, sectors: Set<String>?, cursor: String?): Page<MaintenanceEntry> {
        val (sql, args) = FilteredQuery(
            """select m.sequence_id,m.id,m.event_date,m.sector_id,m.stopped_minutes,m.note,k.name as machine,p.service,
                not $LIVE as reversed from machine_maintenance m
                join machine k on k.plant_id=m.plant_id and k.id=m.machine_id
                left join machine_plan p on p.plant_id=m.plant_id and p.id=m.plan_id
                where m.plant_id=? and m.event_date between ? and ?""",
            plant.value,
            range.from,
            range.until,
        ).andAll("m.sector_id in (${sectors.orEmpty().joinToString(",") { "?" }})", sectors?.toList())
            .before(
                "m.event_date,m.sequence_id",
                pageCursor(cursor, CURSOR_FIELDS) { (day, sequence) -> listOf(LocalDate.parse(day), sequence.toLong()) },
            ).page("m.event_date desc,m.sequence_id desc", Page.SIZE + 1)
        val rows = db.query(
            sql,
            { row, _ ->
                MaintenanceEntry(
                    row.getObject("id", UUID::class.java),
                    row.getObject("event_date", LocalDate::class.java),
                    row.getString("machine"),
                    row.getString("sector_id"),
                    row.getString("service"),
                    row.getInt("stopped_minutes"),
                    row.getString("note"),
                    row.getBoolean("reversed"),
                ) to row.getLong("sequence_id")
            },
            *args,
        )
        return Page.ofKeyed(rows) { entry, sequence -> listOf(entry.day, sequence) }
    }

    override fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String> =
        db.authors("select id,display_actor from machine_maintenance_author", plant, ids)

    /** Por preventiva em uso, a primeira não estornada do índice dela (`ix_machine_maintenance_plan`), da data mais recente para trás. */
    override fun lastDone(plant: PlantId): Map<UUID, LocalDate> = db.query(
        """select p.id,(select m.event_date from machine_maintenance m where m.plant_id=p.plant_id and m.plan_id=p.id and $LIVE
                order by m.event_date desc limit 1) as last_done
            from machine_plan p where p.plant_id=? and p.removed_at is null having last_done is not null""",
        { row, _ -> row.getObject("id", UUID::class.java) to row.getObject("last_done", LocalDate::class.java) },
        plant.value,
    ).toMap()

    override fun stops(plant: PlantId, range: WorkRange): List<Stop> = db.query(
        """select m.sector_id,m.event_date,m.stopped_minutes from machine_maintenance m
            where m.plant_id=? and m.event_date between ? and ? and $LIVE""",
        { row, _ ->
            Stop(row.getString("sector_id"), row.getObject("event_date", LocalDate::class.java), row.getInt("stopped_minutes"))
        },
        plant.value,
        range.from,
        range.until,
    )

    override fun insert(plant: PlantId, maintenance: Maintenance, sectorId: String, actor: Actor) = with(maintenance) {
        db.update(
            """insert into machine_maintenance(plant_id,id,machine_id,plan_id,sector_id,event_date,stopped_minutes,note,
                actor_subject,actor_issuer) values(?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, machineId, preventiveId, sectorId, day, stoppedMinutes, note, actor.subject, actor.issuer,
        )
        Unit
    }

    override fun reverse(plant: PlantId, id: UUID, actor: Actor) {
        db.update(
            "insert into machine_maintenance_reversal(plant_id,maintenance_id,actor_subject,actor_issuer) values(?,?,?,?)",
            plant.value,
            id,
            actor.subject,
            actor.issuer,
        )
    }
}
