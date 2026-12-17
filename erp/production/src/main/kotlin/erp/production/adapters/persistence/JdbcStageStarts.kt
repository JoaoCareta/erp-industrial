package erp.production.adapters.persistence

import erp.access.api.PlantAccess
import erp.production.application.StageStarts
import erp.production.domain.StageStart
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcStageStarts(private val db: JdbcTemplate) : StageStarts {
    override fun open(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageStart>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            val marks = chunk.joinToString(",") { "?" }
            db.query(
                "select * from production_stage_start where plant_id=? and order_id in ($marks) order by started_at,id",
                { row, _ ->
                    row.getObject("order_id", UUID::class.java) to StageStart(
                        row.getObject("id", UUID::class.java),
                        row.getInt("piece_index"),
                        row.getInt("step_index"),
                        Actor(row.getString("actor_issuer"), row.getString("actor_subject")),
                        row.getString("actor_name"),
                        row.getObject("started_at", LocalDateTime::class.java),
                    )
                },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }, { it.second })

    override fun insert(access: PlantAccess, order: UUID, id: UUID, pieceIndex: Int, stepIndex: Int, at: LocalDateTime): Boolean = try {
        db.update(
            """insert into production_stage_start(plant_id, order_id, id, piece_index, step_index, actor_name, actor_issuer, actor_subject,
            started_at) values(?,?,?,?,?,?,?,?,?)""",
            access.plant.value, order, id, pieceIndex, stepIndex, access.actorName, access.actor.issuer, access.actor.subject, at,
        )
        true
    } catch (_: DuplicateKeyException) {
        false
    }

    override fun remove(plant: PlantId, order: UUID, id: UUID): Boolean =
        db.update("delete from production_stage_start where plant_id=? and order_id=? and id=?", plant.value, order, id) == 1

    override fun removeAll(plant: PlantId, order: UUID) {
        db.update("delete from production_stage_start where plant_id=? and order_id=?", plant.value, order)
    }
}
