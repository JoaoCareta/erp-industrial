package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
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

private fun LocalDateTime.utc(): Instant = toInstant(ZoneOffset.UTC)

@Repository
class JdbcMaterialAccounts(private val db: JdbcTemplate) : MaterialAccounts {
    private val account = RowMapper { row, _ ->
        StockAccount(
            row.getObject("material_id", UUID::class.java),
            row.getString("material_code"),
            row.getString("material_name"),
            row.getObject("unit_id", UUID::class.java),
            row.getString("unit_code"),
        )
    }

    override fun find(plant: String, material: UUID) =
        db.query("select * from stock_account where plant_id=? and material_id=?", account, plant, material).singleOrNull()

    override fun all(plant: String): List<StockAccount> = db.query("select * from stock_account where plant_id=?", account, plant)

    override fun open(plant: String, reference: MaterialReference) {
        db.update(
            """insert into stock_account(plant_id,material_id,material_code,material_name,unit_id,unit_code)
            values(?,?,?,?,?,?) on duplicate key update material_id=values(material_id)""",
            plant,
            reference.id,
            reference.code,
            reference.name,
            reference.unitId,
            reference.unitCode,
        )
    }

    override fun lock(plant: String, material: UUID) =
        db.query("select * from stock_account where plant_id=? and material_id=? for update", account, plant, material).singleOrNull()

    override fun movements(plant: String, material: UUID): List<Movement> = db.query(
        """select m.request_id,m.quantity,m.occurred_at,m.kind,m.source_id,
            coalesce(r.order_id,m.order_id) as order_id,m.report_id,r.request_id as receipt_id,r.display_actor as actor_name
            from stock_movement m left join internal_receipt_author r on r.plant_id=m.plant_id and r.movement_id=m.request_id
            where m.plant_id=? and m.material_id=? order by m.sequence_id""",
        { row, _ ->
            Movement(
                row.getObject("request_id", UUID::class.java), row.getBigDecimal("quantity").plain(),
                row.getObject("occurred_at", LocalDateTime::class.java).utc(), MovementKind.valueOf(row.getString("kind")),
                row.getObject("source_id", UUID::class.java), row.getObject("order_id", UUID::class.java),
                row.getObject("report_id", UUID::class.java), row.getObject("receipt_id", UUID::class.java), row.getString("actor_name"),
            )
        },
        plant,
        material,
    )

    override fun releases(plant: String, material: UUID): List<ReservationRelease> = db.query(
        "select order_id,relinquished from stock_reservation where plant_id=? and material_id=? and relinquished>0 order by order_id",
        { row, _ -> ReservationRelease(row.getObject("order_id", UUID::class.java), row.getBigDecimal("relinquished").plain()) },
        plant,
        material,
    )

    override fun reserved(plant: String, material: UUID): BigDecimal = checkNotNull(
        db.queryForObject(
            "select coalesce(sum(quantity - consumed - relinquished),0) from stock_reservation where plant_id=? and material_id=?",
            BigDecimal::class.java,
            plant,
            material,
        ),
    )

    override fun physical(plant: String, material: UUID): BigDecimal = checkNotNull(
        db.queryForObject(
            "select coalesce(sum(quantity),0) from stock_movement where plant_id=? and material_id=?",
            BigDecimal::class.java,
            plant,
            material,
        ),
    )

    override fun requestUsedByOtherMaterial(plant: String, request: UUID, material: UUID) = db.queryForObject(
        "select exists(select 1 from stock_movement where plant_id=? and request_id=? and material_id<>?)",
        Boolean::class.java,
        plant,
        request,
        material,
    ) == true

    override fun reversedSources(plant: String): Set<UUID> = db.queryForList(
        "select source_id from stock_movement where plant_id=? and source_id is not null",
        UUID::class.java,
        plant,
    ).filterNotNull().toSet()

    override fun append(movement: NewMovement) = with(movement) {
        db.update(
            """insert into stock_movement(plant_id,material_id,request_id,kind,quantity,source_id,order_id,report_id,
            actor_issuer,actor_subject,occurred_at) values(?,?,?,?,?,?,?,?,?,?,coalesce(?,utc_timestamp(6)))""",
            plant, material, request, kind.name, quantity, source, order, report, actor.issuer, actor.subject, occurredAt,
        )
        Unit
    }
}

@Repository
class JdbcMaterialWindows(private val db: JdbcTemplate) : MaterialWindows {
    override fun totals(plant: String, start: Instant, end: Instant): Map<UUID, LedgerTotals> = db.query(
        """select material_id,sum(quantity) physical,
                sum(case when consumption_at is not null then -quantity else 0 end) consumed,min(consumption_at) first_consumption_at
            from (select material_id,quantity,case when kind='consumption' and occurred_at>? and occurred_at<=?
                  then occurred_at end consumption_at from stock_movement where plant_id=?) movements group by material_id""",
        { row, _ ->
            row.getObject("material_id", UUID::class.java) to LedgerTotals(
                row.getBigDecimal("physical"),
                row.getBigDecimal("consumed"),
                row.getObject("first_consumption_at", LocalDateTime::class.java)?.utc(),
            )
        },
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
        plant,
    ).toMap()

    override fun reservedByMaterial(plant: String): Map<UUID, BigDecimal> = db.query(
        "select material_id,sum(quantity-consumed-relinquished) reserved from stock_reservation where plant_id=? group by material_id",
        { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("reserved") },
        plant,
    ).toMap()
}

@Repository
class JdbcReservations(private val db: JdbcTemplate) : Reservations {
    override fun insert(plant: String, material: UUID, order: UUID, quantity: BigDecimal) {
        db.update(
            "insert into stock_reservation(plant_id, material_id, order_id, quantity) values(?,?,?,?)",
            plant,
            material,
            order,
            quantity,
        )
    }

    override fun consume(plant: String, material: UUID, order: UUID, quantity: BigDecimal) = db.update(
        """update stock_reservation set consumed=consumed+?
            where plant_id=? and material_id=? and order_id=? and quantity-consumed-relinquished >= ?""",
        quantity,
        plant,
        material,
        order,
        quantity,
    ) > 0

    override fun relinquishRemaining(plant: String, material: UUID, order: UUID) {
        db.update(
            "update stock_reservation set relinquished=quantity-consumed where plant_id=? and material_id=? and order_id=?",
            plant,
            material,
            order,
        )
    }
}

@Repository
class JdbcInternalLots(private val db: JdbcTemplate) : InternalLots {
    override fun receipts(plant: String, order: UUID): List<InternalReceipt> = db.query(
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
        plant,
        order,
    )

    override fun available(plant: String, material: UUID): BigDecimal = checkNotNull(
        db.queryForObject(
            """select (select coalesce(sum(quantity),0) from stock_movement where plant_id=? and material_id=?)
            - (select coalesce(sum(quantity-consumed-relinquished),0) from stock_reservation where plant_id=? and material_id=?)""",
            BigDecimal::class.java,
            plant,
            material,
            plant,
            material,
        ),
    )

    override fun record(
        plant: String,
        order: UUID,
        request: UUID,
        material: MaterialReference,
        quantity: Int,
        lost: Int,
        movement: UUID?,
        actor: Actor,
        actorName: String,
        at: LocalDateTime,
    ) {
        db.update(
            """insert into internal_receipt(plant_id,order_id,request_id,material_id,unit_id,accepted,lost,movement_id,
            actor_name,actor_subject,actor_issuer,received_at) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant, order, request, material.id, material.unitId, quantity, lost, movement, actorName, actor.subject, actor.issuer, at,
        )
    }

    override fun remaining(plant: String, material: UUID): List<InternalLot> = db.query(
        """select r.movement_id,r.accepted-coalesce((select sum(c.quantity) from internal_consumption c
                where c.plant_id=r.plant_id and c.receipt_movement=r.movement_id),0) as remainder
            from internal_receipt r join stock_movement m on m.plant_id=r.plant_id and m.request_id=r.movement_id
            where r.plant_id=? and r.material_id=? having remainder>0 order by m.sequence_id""",
        { row, _ -> InternalLot(row.getObject(1, UUID::class.java), row.getBigDecimal(2)) },
        plant,
        material,
    )

    override fun link(plant: String, receipt: UUID, consumption: UUID, quantity: BigDecimal) {
        db.update(
            "insert into internal_consumption(plant_id,receipt_movement,consumption_movement,quantity) values(?,?,?,?)",
            plant,
            receipt,
            consumption,
            quantity,
        )
    }

    override fun consumptions(plant: String, order: UUID): List<InternalUse> = db.query(
        """select m.order_id,m.report_id,m.request_id,sum(c.quantity) from internal_receipt r
            join internal_consumption c on c.plant_id=r.plant_id and c.receipt_movement=r.movement_id
            join stock_movement m on m.plant_id=c.plant_id and m.request_id=c.consumption_movement
            where r.plant_id=? and r.order_id=? group by m.sequence_id,m.order_id,m.report_id,m.request_id order by m.sequence_id""",
        { row, _ ->
            InternalUse(
                row.getObject(1, UUID::class.java),
                row.getObject(2, UUID::class.java),
                row.getObject(3, UUID::class.java),
                row.getBigDecimal(4),
            )
        },
        plant,
        order,
    )
}
