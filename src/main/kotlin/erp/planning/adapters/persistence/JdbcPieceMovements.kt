package erp.planning.adapters.persistence

import erp.planning.application.PieceMovements
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEvent
import erp.planning.domain.PartMoveKind
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcPieceMovements(private val db: JdbcTemplate) : PieceMovements {
    override fun all(plant: PlantId): List<PartEvent> =
        db.query("select * from piece_movement where plant_id=? order by created_at,id", { row, _ ->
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
        }, plant.value)

    override fun totals(plant: PlantId): Map<UUID, PartBalance> = db.query(
        "select part_id,sum(physical_delta) physical,sum(reserved_delta) reserved from piece_movement where plant_id=? group by part_id",
        { row, _ -> row.getObject("part_id", UUID::class.java) to PartBalance(row.getLong("physical"), row.getLong("reserved")) },
        plant.value,
    ).toMap()

    override fun insert(plant: PlantId, event: PartEvent, actor: Actor) = with(event) {
        db.update(
            """insert into piece_movement(plant_id,part_id,id,kind,quantity,physical_delta,reserved_delta,reason,origin,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, partId, id, kind.key, quantity, physical, reserved, reason, origin, actor.subject, actor.issuer,
        )
        Unit
    }
}
