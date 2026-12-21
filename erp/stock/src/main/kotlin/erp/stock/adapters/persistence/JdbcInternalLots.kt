package erp.stock.adapters.persistence

import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalReceiving
import erp.stock.api.InternalUse
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.ReservationRelease
import erp.stock.application.InternalLots
import erp.stock.application.LedgerTotals
import erp.stock.application.MaterialAccounts
import erp.stock.application.MaterialWindows
import erp.stock.application.NewMovement
import erp.stock.application.Reservations
import erp.stock.domain.InternalLot
import erp.stock.domain.StockAccount
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcInternalLots(private val db: JdbcTemplate) : InternalLots {
    override fun receipts(plant: PlantId, order: UUID): List<InternalReceipt> = db.query(
        """select request_id,accepted,lost,display_actor,received_at from internal_receipt_author
           where plant_id=? and order_id=? order by received_at,request_id""",
        { row, _ ->
            InternalReceipt(
                row.getObject(1, UUID::class.java),
                row.getInt(2),
                row.getInt(3),
                row.getString(4),
                row.getObject(5, LocalDateTime::class.java).utc().toString(),
            )
        },
        plant.value,
        order,
    )

    override fun settled(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long> = orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select order_id,sum(accepted+lost) settled from internal_receipt
                where plant_id=? and order_id in (${chunk.marks()}) group by order_id""",
            { row, _ -> row.getObject("order_id", UUID::class.java) to row.getLong("settled") },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun available(plant: PlantId, material: UUID): BigDecimal = db.one(
        """select (select coalesce(sum(quantity),0) from stock_movement where plant_id=? and material_id=?)
        - (select coalesce(sum(quantity-consumed-relinquished),0) from stock_reservation where plant_id=? and material_id=?)""",
        BigDecimal::class.java,
        plant.value,
        material,
        plant.value,
        material,
    )

    override fun record(plant: PlantId, receiving: InternalReceiving, movement: UUID?, actor: Actor, actorName: String, at: LocalDateTime) {
        db.update(
            """insert into internal_receipt(plant_id,order_id,request_id,material_id,unit_id,accepted,lost,movement_id,
            actor_name,actor_subject,actor_issuer,received_at) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, receiving.order, receiving.request, receiving.material.id, receiving.material.unitId, receiving.quantity,
            receiving.lost, movement, actorName, actor.subject, actor.issuer, at,
        )
    }

    override fun remaining(plant: PlantId, materials: Collection<UUID>): Map<UUID, List<InternalLot>> =
        materials.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select r.material_id,r.movement_id,r.accepted-coalesce((select sum(c.quantity) from internal_consumption c
                    where c.plant_id=r.plant_id and c.receipt_movement=r.movement_id and not exists(select 1 from stock_movement x
                    where x.plant_id=c.plant_id and x.material_id=r.material_id and x.source_id=c.consumption_movement)),0) as remainder
                from internal_receipt r join stock_movement m on m.plant_id=r.plant_id and m.request_id=r.movement_id
                where r.plant_id=? and r.material_id in (${chunk.marks()}) having remainder>0 order by m.sequence_id""",
                { row, _ ->
                    row.getObject(1, UUID::class.java) to
                        InternalLot(row.getObject(2, UUID::class.java), Quantity.of(row.getBigDecimal(3)))
                },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }, { it.second })

    override fun link(plant: PlantId, receipt: UUID, consumption: UUID, quantity: BigDecimal) {
        db.update(
            "insert into internal_consumption(plant_id,receipt_movement,consumption_movement,quantity) values(?,?,?,?)",
            plant.value,
            receipt,
            consumption,
            quantity,
        )
    }

    override fun consumptions(plant: PlantId, order: UUID): List<InternalUse> = db.query(
        """select m.order_id,m.report_id,m.request_id,sum(c.quantity) from internal_receipt r
            join internal_consumption c on c.plant_id=r.plant_id and c.receipt_movement=r.movement_id
            join stock_movement m on m.plant_id=c.plant_id and m.request_id=c.consumption_movement
            where r.plant_id=? and r.order_id=? and not exists(select 1 from stock_movement x
                where x.plant_id=m.plant_id and x.material_id=m.material_id and x.source_id=m.request_id)
            group by m.sequence_id,m.order_id,m.report_id,m.request_id order by m.sequence_id""",
        { row, _ ->
            InternalUse(
                row.getObject(1, UUID::class.java),
                row.getObject(2, UUID::class.java),
                row.getObject(3, UUID::class.java),
                Quantity.of(row.getBigDecimal(4)),
            )
        },
        plant.value,
        order,
    )
}
