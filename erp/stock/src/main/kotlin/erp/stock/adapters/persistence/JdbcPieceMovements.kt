package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.pageCursor
import erp.shared.kernel.stored
import erp.stock.api.PartBalance
import erp.stock.application.PieceMovements
import erp.stock.domain.PartEntry
import erp.stock.domain.PartEvent
import erp.stock.domain.PartMoveKind
import erp.stock.domain.PartMoveTotal
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcPieceMovements(private val db: JdbcTemplate, private val named: NamedParameterJdbcTemplate) : PieceMovements {
    private companion object {
        /** SQL fixo: a peça e o cursor entram só como parâmetros. */
        const val PAGE = """select m.*,exists(select 1 from piece_movement r where r.plant_id=m.plant_id and r.origin=m.id) reversed
            from piece_movement m where m.plant_id=:plant and m.part_id=:part
            and (:first or (m.created_at,m.id)<(:at,:id)) order by m.created_at desc,m.id desc limit :size"""
    }

    private val event = RowMapper { row, _ ->
        PartEvent(
            row.getObject("id", UUID::class.java),
            row.getObject("part_id", UUID::class.java),
            stored<PartMoveKind>(row.getString("kind")),
            row.getInt("quantity"),
            row.getInt("physical_delta"),
            row.getInt("reserved_delta"),
            row.getString("reason"),
            row.getObject("origin", UUID::class.java),
        )
    }

    override fun forMove(plant: PlantId, id: UUID, part: UUID): List<PartEvent> = db.query(
        "select * from piece_movement where plant_id=? and (id=? or part_id=?) order by created_at,id",
        event,
        plant.value,
        id,
        part,
    )

    override fun page(plant: PlantId, part: UUID, cursor: String?): Page<PartEntry> {
        val after = pageCursor(cursor, 2) { listOf(LocalDateTime.parse(it[0]), UUID.fromString(it[1])) }
        val rows = named.query(PAGE, pageArgs(plant, part, after)) { row, n ->
            entry(row, n) to
                row.getObject("created_at", LocalDateTime::class.java)
        }
        return Page.ofKeyed(rows) { entry, created -> listOf(created, entry.id) }
    }

    /** Sem cursor, `first`. */
    private fun pageArgs(plant: PlantId, part: UUID, after: List<Any>?) = mapOf(
        "plant" to plant.value,
        "part" to part,
        "first" to (after == null),
        "at" to after?.get(0),
        "id" to after?.get(1),
        "size" to Page.SIZE + 1,
    )

    private fun entry(row: ResultSet, n: Int) =
        with(event.mapRow(row, n)) { PartEntry(id, partId, kind, quantity, physical, reserved, reason, origin, row.getBoolean("reversed")) }

    override fun totals(plant: PlantId, parts: Set<UUID>?): Map<UUID, PartBalance> = named.query(
        """select part_id,sum(physical_delta) physical,sum(reserved_delta) reserved from piece_movement
            where plant_id=:plant and (:allParts or part_id in (:parts)) group by part_id""",
        mapOf("plant" to plant.value, "allParts" to (parts == null), "parts" to parts.orEmpty().ifEmpty { setOf(UUID(0, 0)) }),
    ) { row, _ -> row.getObject("part_id", UUID::class.java) to PartBalance(row.getLong("physical"), row.getLong("reserved")) }.toMap()

    override fun byKind(plant: PlantId, part: UUID): List<PartMoveTotal> = db.query(
        """select m.kind,o.kind origin_kind,sum(m.physical_delta) physical,sum(m.reserved_delta) reserved from piece_movement m
            left join piece_movement o on o.plant_id=m.plant_id and o.id=m.origin
            where m.plant_id=? and m.part_id=? group by m.kind,o.kind""",
        { row, _ ->
            PartMoveTotal(
                stored(row.getString("kind")),
                row.getString("origin_kind")?.let { stored<PartMoveKind>(it) },
                row.getLong("physical"),
                row.getLong("reserved"),
            )
        },
        plant.value,
        part,
    )

    override fun insert(plant: PlantId, event: PartEvent, actor: Actor) = with(event) {
        db.update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,origin,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, partId, id, kind.key, quantity, physical, reserved, reason, origin, actor.subject, actor.issuer,
        )
        Unit
    }
}
