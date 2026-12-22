package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalUse
import erp.stock.api.ItemUse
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
import erp.stock.domain.MaterialTotals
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
    /** A devolução de um estorno (Economia) desconta a baixa que desfez, no instante dela: o apontamento estornado sai da janela. */
    override fun totals(plant: PlantId, start: Instant, end: Instant, material: UUID?): Map<UUID, LedgerTotals> = db.query(
        """select material_id,sum(quantity) physical,sum(case when used_at is not null then -quantity else 0 end) consumed
            from (select material_id,quantity,kind,case when used_at>? and used_at<=? then used_at end used_at from (
                select m.material_id,m.quantity,m.kind,case m.kind when 'consumption' then m.occurred_at when 'return' then s.occurred_at
                end used_at from stock_movement m left join stock_movement s on m.kind='return' and s.plant_id=m.plant_id
                and s.material_id=m.material_id and s.request_id=m.source_id where m.plant_id=? and (? or m.material_id=?)) dated) movements
            group by material_id""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to LedgerTotals(
                row.getBigDecimal("physical"),
                row.getBigDecimal("consumed"),
            )
        },
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
        plant.value,
        material == null,
        material,
    ).toMap()

    override fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse> = db.query(
        """select material_id,used_at,quantity from (
                select m.material_id,-m.quantity quantity,case m.kind when 'consumption' then m.occurred_at else s.occurred_at end used_at
                from stock_movement m left join stock_movement s on m.kind='return' and s.plant_id=m.plant_id
                    and s.material_id=m.material_id and s.request_id=m.source_id
                where m.plant_id=? and m.kind in ('consumption','return')) dated
            where used_at>? and used_at<=?""",
        { row, _ ->
            ItemUse(
                row.getObject("material_id", UUID::class.java),
                row.getObject("used_at", LocalDateTime::class.java).utc(),
                Quantity.of(row.getBigDecimal("quantity")),
            )
        },
        plant.value,
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
    )

    override fun reservedByMaterial(plant: PlantId, material: UUID?): Map<UUID, BigDecimal> = db.query(
        """select material_id,sum(quantity-consumed-relinquished) reserved from stock_reservation
        where plant_id=? and (? or material_id=?) group by material_id""",
        { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("reserved") },
        plant.value,
        material == null,
        material,
    ).toMap()

    override fun current(plant: PlantId): Map<UUID, MaterialTotals> = db.query(
        """select material_id,sum(physical) physical,sum(reserved) reserved,max(moved) opened from (
                select material_id,quantity physical,0 reserved,1 moved from stock_movement where plant_id=?
                union all
                select material_id,0,quantity-consumed-relinquished,0 from stock_reservation where plant_id=?
            ) balance group by material_id""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to MaterialTotals(
                Quantity.of(row.getBigDecimal("physical")),
                Quantity.of(row.getBigDecimal("reserved")),
                row.getBoolean("opened"),
            )
        },
        plant.value,
        plant.value,
    ).toMap()

    override fun free(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal> =
        materials.distinct().chunked(IN_CHUNK).flatMap { db.freeBalances(plant, it).toList() }.toMap()

    override fun negative(plant: PlantId): List<StockAlert> = db.query(
        """select a.material_id,a.material_name,a.unit_code,b.free,(select m.order_id from stock_movement m
                where m.plant_id=a.plant_id and m.material_id=a.material_id and m.kind='consumption'
                and not exists (select 1 from stock_movement r where r.plant_id=m.plant_id and r.material_id=m.material_id
                    and r.kind='return' and r.source_id=m.request_id)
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
