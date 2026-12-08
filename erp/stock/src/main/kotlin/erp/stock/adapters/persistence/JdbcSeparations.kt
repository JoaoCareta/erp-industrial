package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyEffect
import erp.stock.api.KitBalance
import erp.stock.api.Separation
import erp.stock.application.FinishedAccounts
import erp.stock.application.Separations
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcSeparations(private val db: JdbcTemplate) : Separations {
    private val named = NamedParameterJdbcTemplate(db)
    private val separation = RowMapper { row, _ ->
        Separation(row.getObject("id", UUID::class.java), row.getInt("quantity"), row.getInt("consumed"), row.getBoolean("cancelled"))
    }

    override fun effects(plant: PlantId, parts: Set<UUID>?): Map<UUID, AssemblyEffect> = named.query(
        """select c.part_id,sum(c.per_kit*s.consumed) used,
            sum(c.per_kit*case when s.cancelled then 0 else s.quantity-s.consumed end) reserved
        from assembly_separation_balance s join assembly_component c
          on s.plant_id=c.plant_id and s.order_id=c.order_id and s.id=c.separation_id
        where s.plant_id=:plant and (:allParts or c.part_id in (:parts)) group by c.part_id""",
        mapOf("plant" to plant.value, "allParts" to (parts == null), "parts" to parts.orEmpty().ifEmpty { setOf(UUID(0, 0)) }),
    ) { row, _ -> row.getObject("part_id", UUID::class.java) to AssemblyEffect(row.getLong("used"), row.getLong("reserved")) }.toMap()

    override fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<Separation>> {
        if (orders.isEmpty()) return emptyMap()
        return named.query(
            "select * from assembly_separation_balance where plant_id=:plant and order_id in (:orders) order by created_at,id",
            mapOf("plant" to plant.value, "orders" to orders),
        ) { row, index -> row.getObject("order_id", UUID::class.java) to separation.mapRow(row, index) }
            .groupBy({ it.first }, { it.second })
    }

    override fun touchParts(plant: PlantId, parts: List<UUID>) {
        for (part in parts) {
            db.update(
                "insert into piece_account(plant_id,part_id) values(?,?) on duplicate key update part_id=values(part_id)",
                plant.value,
                part,
            )
        }
    }

    override fun insert(plant: PlantId, order: UUID, key: UUID, quantity: Int, parts: Map<UUID, Int>, actor: Actor) {
        db.update(
            "insert into assembly_separation(plant_id,order_id,id,quantity,actor_issuer,actor_subject) values(?,?,?,?,?,?)",
            plant.value,
            order,
            key,
            quantity,
            actor.issuer,
            actor.subject,
        )
        for ((part, perKit) in parts) {
            db.update(
                "insert into assembly_component(plant_id,order_id,separation_id,part_id,per_kit) values(?,?,?,?,?)",
                plant.value,
                order,
                key,
                part,
                perKit,
            )
        }
    }

    override fun cancel(plant: PlantId, order: UUID, key: UUID, actor: Actor) {
        db.update(
            """update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6),cancelled_issuer=?,cancelled_by=?
            where plant_id=? and order_id=? and id=? and not cancelled""",
            actor.issuer,
            actor.subject,
            plant.value,
            order,
            key,
        )
    }

    override fun cancelAll(plant: PlantId, order: UUID) {
        db.update(
            "update assembly_separation set cancelled=true,cancelled_at=utc_timestamp(6) where plant_id=? and order_id=? and not cancelled",
            plant.value,
            order,
        )
    }

    override fun assigned(plant: PlantId, order: UUID, receipt: UUID): Map<UUID, Int> = db.query(
        "select separation_id,quantity from assembly_receipt where plant_id=? and order_id=? and receipt_id=?",
        { row, _ -> row.getObject("separation_id", UUID::class.java) to row.getInt("quantity") },
        plant.value,
        order,
        receipt,
    ).toMap()

    override fun assign(plant: PlantId, order: UUID, separation: UUID, receipt: UUID, quantity: Int) {
        db.update(
            """insert into assembly_receipt(plant_id,order_id,separation_id,receipt_id,quantity) values(?,?,?,?,?)
            on duplicate key update quantity=values(quantity)""",
            plant.value,
            order,
            separation,
            receipt,
            quantity,
        )
    }
}
