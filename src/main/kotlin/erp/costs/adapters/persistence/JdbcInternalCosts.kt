package erp.costs.adapters.persistence

import erp.costs.application.InternalCostRepository
import erp.costs.domain.InternalCost
import erp.shared.kernel.Actor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.util.UUID

@Repository
class JdbcInternalCosts(private val db: JdbcTemplate) : InternalCostRepository {
    override fun find(plant: String, order: UUID): InternalCost? = db.query(
        "select estimated_unit_cost,estimate_source,final_total from internal_order_cost where plant_id=? and order_id=?",
        { row, _ -> InternalCost(row.getBigDecimal(1), row.getString(2), row.getBigDecimal(3)) },
        plant,
        order,
    ).singleOrNull()

    override fun insert(plant: String, order: UUID, unitCost: BigDecimal, source: String, actor: Actor) {
        db.update(
            """insert into internal_order_cost(plant_id,order_id,estimated_unit_cost,estimate_source,estimated_by,estimated_issuer)
            values(?,?,?,?,?,?)""",
            plant,
            order,
            unitCost,
            source,
            actor.subject,
            actor.issuer,
        )
    }

    override fun finalize(plant: String, order: UUID, total: BigDecimal) {
        db.update("update internal_order_cost set final_total=? where plant_id=? and order_id=?", total, plant, order)
    }

    override fun estimates(plant: String, orders: Collection<UUID>): Map<UUID, BigDecimal> = orders.chunked(250).flatMap { ids ->
        db.query(
            "select order_id,estimated_unit_cost from internal_order_cost where plant_id=? and order_id in (${ids.joinToString(",") {
                "?"
            }})",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getBigDecimal(2) },
            plant,
            *ids.toTypedArray(),
        )
    }.toMap()
}
