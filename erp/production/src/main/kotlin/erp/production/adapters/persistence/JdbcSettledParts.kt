package erp.production.adapters.persistence

import erp.production.application.SettledPartTotals
import erp.production.domain.PartCount
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** O único que grava `production_settled_part` e `parts_settled_at` (ADR 0045, `partTotalsHaveOneWriter`). */
@Repository
class JdbcSettledParts(private val db: JdbcTemplate) : SettledPartTotals {
    override fun totals(plant: PlantId): Map<UUID, PartCount> = db.query(
        "select part_id,completed,assembled from production_settled_part where plant_id=?",
        { row, _ -> row.getObject("part_id", UUID::class.java) to PartCount(row.getLong("completed"), row.getLong("assembled")) },
        plant.value,
    ).toMap()

    override fun settle(plant: PlantId, order: UUID, parts: Map<UUID, PartCount>) {
        for ((part, count) in parts) {
            db.update(
                """insert into production_settled_part(plant_id,part_id,completed,assembled) values(?,?,?,?)
                on duplicate key update completed=completed+values(completed),assembled=assembled+values(assembled)""",
                plant.value,
                part,
                count.completed,
                count.assembled,
            )
        }
        db.update("update production_order set parts_settled_at=utc_timestamp(6) where plant_id=? and id=?", plant.value, order)
    }

    /** O total que não cobre a parcela da OS já divergiu: a operação para, em vez de gravar outro número. */
    override fun reopen(plant: PlantId, order: UUID, parts: Map<UUID, PartCount>) {
        for ((part, count) in parts) {
            val taken = db.update(
                """update production_settled_part set completed=completed-?,assembled=assembled-?
                where plant_id=? and part_id=? and completed>=? and assembled>=?""",
                count.completed,
                count.assembled,
                plant.value,
                part,
                count.completed,
                count.assembled,
            ) == 1
            check(taken) { "O total das OS encerradas não tem a parcela da OS $order na peça $part" }
        }
        db.update("update production_order set parts_settled_at=null where plant_id=? and id=?", plant.value, order)
    }
}
