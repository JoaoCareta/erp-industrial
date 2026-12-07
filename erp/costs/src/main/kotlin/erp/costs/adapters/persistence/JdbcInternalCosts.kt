package erp.costs.adapters.persistence

import erp.costs.application.InternalCostRepository
import erp.costs.domain.InternalCost
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.util.UUID

@Repository
class JdbcInternalCosts(private val db: JdbcTemplate) : InternalCostRepository {
    override fun find(plant: PlantId, order: UUID): InternalCost? = db.query(
        "select estimated_unit_cost,estimate_source,final_total from internal_order_cost where plant_id=? and order_id=?",
        { row, _ -> InternalCost(row.getBigDecimal(1), row.getString(2), row.getBigDecimal(3)?.let(Money::of)) },
        plant.value,
        order,
    ).singleOrNull()

    override fun insert(plant: PlantId, order: UUID, unitCost: BigDecimal, source: String, actor: Actor) {
        db.update(
            """insert into internal_order_cost(plant_id,order_id,estimated_unit_cost,estimate_source,estimated_by,estimated_issuer)
            values(?,?,?,?,?,?)""",
            plant.value,
            order,
            unitCost,
            source,
            actor.subject,
            actor.issuer,
        )
    }

    override fun correctEstimate(plant: PlantId, order: UUID, unitCost: BigDecimal, source: String) {
        db.update(
            "update internal_order_cost set estimated_unit_cost=?,estimate_source=? where plant_id=? and order_id=?",
            unitCost,
            source,
            plant.value,
            order,
        )
    }

    override fun finalize(plant: PlantId, order: UUID, total: BigDecimal) {
        db.update("update internal_order_cost set final_total=? where plant_id=? and order_id=?", total, plant.value, order)
    }

    override fun estimates(plant: PlantId, orders: Collection<UUID>): Map<UUID, BigDecimal> = orders.chunked(IN_CHUNK).flatMap { ids ->
        db.query(
            "select order_id,estimated_unit_cost from internal_order_cost where plant_id=? and order_id in (${ids.joinToString(",") {
                "?"
            }})",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getBigDecimal(2) },
            plant.value,
            *ids.toTypedArray(),
        )
    }.toMap()
}
