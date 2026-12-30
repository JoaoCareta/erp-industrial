package erp.stock.adapters.persistence

import erp.shared.kernel.GroupId
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.stock.application.PartOffer
import erp.stock.application.PartOffers
import erp.stock.domain.PartStage
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcPartOffers(private val db: JdbcTemplate) : PartOffers {
    private val offered = RowMapper { row, _ ->
        val offer = PartOffer(
            PlantId(row.getString("plant_id")),
            GroupId(row.getString("group_id")),
            row.getObject("part_id", UUID::class.java),
            row.getString("stage"),
        )
        offer to row.getObject("movement_id", UUID::class.java)
    }

    override fun add(group: GroupId, plant: PlantId, entered: Map<UUID, PartStage>) {
        db.batchUpdate(
            "insert into part_offer(plant_id,movement_id,group_id,part_id,stage) values(?,?,?,?,?)",
            entered.map { (key, at) -> arrayOf<Any?>(plant.value, key, group.value, at.partId, at.stage) },
        )
    }

    override fun pending(plant: PlantId): Map<PartOffer, List<UUID>> =
        db.query("select * from part_offer where plant_id=?", offered, plant.value).byOffer()

    override fun pending(): Map<PartOffer, List<UUID>> = db.query("select * from part_offer", offered).byOffer()

    override fun remove(plant: PlantId, movements: List<UUID>) = movements.chunked(IN_CHUNK).forEach { chunk ->
        db.update("delete from part_offer where plant_id=? and movement_id in (${chunk.marks()})", plant.value, *chunk.toTypedArray())
    }

    private fun List<Pair<PartOffer, UUID>>.byOffer() = groupBy({ it.first }, { it.second })
}
