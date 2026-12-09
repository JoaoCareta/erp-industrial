package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalUse
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.ReservationRelease
import erp.stock.api.StockAlert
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
class JdbcMaterialWindows(private val db: JdbcTemplate) : MaterialWindows {
    override fun totals(plant: PlantId, start: Instant, end: Instant, material: UUID?): Map<UUID, LedgerTotals> = db.query(
        """select material_id,sum(quantity) physical,
                sum(case when consumption_at is not null then -quantity else 0 end) consumed,min(consumption_at) first_consumption_at
            from (select material_id,quantity,case when kind='consumption' and occurred_at>? and occurred_at<=?
                  then occurred_at end consumption_at from stock_movement where plant_id=? and (? or material_id=?)) movements
            group by material_id""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to LedgerTotals(
                row.getBigDecimal("physical"),
                row.getBigDecimal("consumed"),
                row.getObject("first_consumption_at", LocalDateTime::class.java)?.utc(),
            )
        },
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
        plant.value,
        material == null,
        material,
    ).toMap()

    override fun reservedByMaterial(plant: PlantId, material: UUID?): Map<UUID, BigDecimal> = db.query(
        """select material_id,sum(quantity-consumed-relinquished) reserved from stock_reservation
        where plant_id=? and (? or material_id=?) group by material_id""",
        { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("reserved") },
        plant.value,
        material == null,
        material,
    ).toMap()

    override fun free(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal> =
        materials.distinct().chunked(IN_CHUNK).flatMap { db.freeBalances(plant, it).toList() }.toMap()

    override fun negative(plant: PlantId): List<StockAlert> = db.query(
        """select a.material_id,a.material_name,a.unit_code,b.free,(select m.order_id from stock_movement m
                where m.plant_id=a.plant_id and m.material_id=a.material_id and m.kind='consumption'
                order by m.sequence_id desc limit 1) order_id
            from (select material_id,sum(quantity) free from (
                select material_id,quantity from stock_movement where plant_id=?
                union all
                select material_id,-(quantity-consumed-relinquished) from stock_reservation where plant_id=?
            ) balance group by material_id having free<0) b
            join stock_account a on a.plant_id=? and a.material_id=b.material_id order by a.material_name,a.material_id""",
        { row, _ ->
            StockAlert(
                row.getObject("material_id", UUID::class.java),
                row.getString("material_name"),
                row.getString("unit_code"),
                Quantity.of(row.getBigDecimal("free")),
                row.getObject("order_id", UUID::class.java),
            )
        },
        plant.value,
        plant.value,
        plant.value,
    )
}
