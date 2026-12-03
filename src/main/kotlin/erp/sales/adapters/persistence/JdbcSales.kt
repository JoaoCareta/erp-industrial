package erp.sales.adapters.persistence

import erp.sales.application.SaleRepository
import erp.sales.application.SaleSearch
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.sales.domain.SaleStatus
import erp.shared.kernel.Actor
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import erp.shared.kernel.pageCursor
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcSales(private val db: JdbcTemplate) : SaleRepository {
    private val sale = RowMapper { row, _ ->
        val shipped = row.getInt("shipped")
        val status = when {
            row.getBoolean("legacy") -> SaleStatus.LEGACY
            row.getDate("cancelled_on") != null -> SaleStatus.CANCELLED
            shipped == row.getInt("quantity") -> SaleStatus.SHIPPED
            else -> SaleStatus.CONFIRMED
        }
        Sale(
            row.getObject("request_id", UUID::class.java), row.getObject("product_id", UUID::class.java),
            row.getObject("sale_date", LocalDate::class.java), row.getString("channel"), row.getInt("quantity"),
            Money.of(row.getBigDecimal("unit_price")), status, shipped, row.getInt("adjusted"), row.getInt("inspected"),
            row.getString("channel_id"), row.getBigDecimal("reference_price")?.let(Money::of),
        )
    }

    override fun page(plant: PlantId, search: SaleSearch?, cursor: String?): Page<Sale> {
        val after = pageCursor(cursor, 3) { listOf(LocalDate.parse(it[0]), LocalDateTime.parse(it[1]), UUID.fromString(it[2])) }
        val sql = StringBuilder("select * from product_sale where plant_id=?")
        val args = mutableListOf<Any>(plant.value)
        if (search != null) {
            val pattern = Search.contains(search.text.lowercase())
            sql.append(
                " and (lower(channel) like ? or date_format(sale_date,'%Y-%m-%d') like ? or date_format(sale_date,'%d/%m/%Y') like ?",
            )
            args.addAll(listOf(pattern, pattern, pattern))
            for (product in search.products) {
                sql.append(" or product_id=?")
                args += product
            }
            sql.append(")")
        }
        if (after != null) {
            sql.append(" and (sale_date,created_at,request_id)<(?,?,?)")
            args.addAll(after)
        }
        sql.append(" order by sale_date desc,created_at desc,request_id desc limit ?")
        args += Page.SIZE + 1
        val rows = db.query(sql.toString(), { row, n ->
            sale.mapRow(row, n)!! to row.getObject("created_at", LocalDateTime::class.java)
        }, *args.toTypedArray())
        return Page.of(rows) { (sale, created) -> listOf(sale.date, created, sale.id) }.map { page -> page.map { it.first } }
    }

    override fun find(plant: PlantId, id: UUID, lock: Boolean): Sale? = db.query(
        "select * from product_sale where plant_id=? and request_id=?" + if (lock) " for update" else "",
        sale,
        plant.value,
        id,
    ).singleOrNull()

    override fun cancelledOn(plant: PlantId, id: UUID): LocalDate? =
        db.queryForObject("select cancelled_on from product_sale where plant_id=? and request_id=?", LocalDate::class.java, plant.value, id)

    override fun insert(plant: PlantId, sale: Sale, actor: Actor) = with(sale) {
        db.update(
            """insert into product_sale(plant_id,request_id,product_id,sale_date,channel,quantity,unit_price,actor_subject,actor_issuer,
            channel_id,reference_price) values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, productId, date, channel, quantity, unitPrice?.amount, actor.subject, actor.issuer,
            channelId, referencePrice?.amount,
        )
        Unit
    }

    override fun addShipped(plant: PlantId, id: UUID, kits: Int) {
        db.update("update product_sale set shipped=shipped+? where plant_id=? and request_id=?", kits, plant.value, id)
    }

    override fun cancel(plant: PlantId, id: UUID, on: LocalDate, actor: Actor) {
        db.update(
            "update product_sale set cancelled_on=?,cancelled_by=?,cancelled_issuer=? where plant_id=? and request_id=?",
            on,
            actor.subject,
            actor.issuer,
            plant.value,
            id,
        )
    }

    override fun dispatches(plant: PlantId, id: UUID): List<SaleDispatch> = db.query(
        """select d.id,d.event_date,d.quantity,
        coalesce(sum(case when e.kind='adjustment' then e.quantity end),0) as adjusted,
        coalesce(sum(case when e.kind='inspection' then e.quantity end),0) as inspected
        from sale_dispatch d left join sale_return_event e on e.plant_id=d.plant_id and e.sale_id=d.sale_id and e.dispatch_id=d.id
        where d.plant_id=? and d.sale_id=? group by d.id,d.event_date,d.quantity order by d.event_date,d.id""",
        { row, _ ->
            SaleDispatch(
                row.getObject("id", UUID::class.java),
                row.getObject("event_date", LocalDate::class.java),
                row.getInt("quantity"),
                row.getInt("adjusted"),
                row.getInt("inspected"),
            )
        },
        plant.value,
        id,
    )

    override fun insertDispatch(plant: PlantId, sale: UUID, id: UUID, on: LocalDate, kits: Int, actor: Actor) {
        db.update(
            "insert into sale_dispatch(plant_id,sale_id,id,event_date,quantity,actor_subject,actor_issuer) values(?,?,?,?,?,?,?)",
            plant.value,
            sale,
            id,
            on,
            kits,
            actor.subject,
            actor.issuer,
        )
    }

    override fun returnEvent(plant: PlantId, sale: UUID, dispatch: UUID, kind: ReturnKind, id: UUID): ReturnRecord? = db.query(
        "select * from sale_return_event where plant_id=? and sale_id=? and dispatch_id=? and kind=? and id=?",
        { row, _ ->
            ReturnRecord(
                stored<ReturnKind>(row.getString("kind")),
                row.getObject("event_date", LocalDate::class.java),
                row.getInt("quantity"),
                row.getInt("damaged"),
                row.getString("reason"),
            )
        },
        plant.value,
        sale,
        dispatch,
        kind.key,
        id,
    ).singleOrNull()

    /** Grava o evento e atualiza o acumulado da venda no mesmo livro (ajustado ou inspecionado). */
    override fun insertReturn(plant: PlantId, sale: UUID, dispatch: UUID, id: UUID, record: ReturnRecord, actor: Actor) {
        db.update(
            """insert into sale_return_event(plant_id,sale_id,dispatch_id,id,kind,event_date,quantity,damaged,
            reason,actor_subject,actor_issuer) values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, sale, dispatch, id, record.kind.key,
            record.date, record.quantity, record.damaged, record.reason, actor.subject, actor.issuer,
        )
        val column = when (record.kind) {
            ReturnKind.INSPECTION -> "inspected"
            ReturnKind.ADJUSTMENT -> "adjusted"
        }
        db.update("update product_sale set $column=$column+? where plant_id=? and request_id=?", record.quantity, plant.value, sale)
    }
}
