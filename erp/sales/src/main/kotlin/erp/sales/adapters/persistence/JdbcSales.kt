package erp.sales.adapters.persistence

import erp.sales.application.SaleRepository
import erp.sales.application.SaleSearch
import erp.sales.domain.Inspection
import erp.sales.domain.InspectionReversal
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.sales.domain.StoredReversal
import erp.shared.adapters.persistence.authors
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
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
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcSales(private val db: JdbcTemplate) : SaleRepository {
    private val sale = RowMapper { row, _ ->
        val shipped = row.getInt("shipped")
        val status = Sale.status(row.getBoolean("legacy"), row.getDate("cancelled_on") != null, shipped, row.getInt("quantity"))
        Sale(
            row.getObject("request_id", UUID::class.java), row.getObject("product_id", UUID::class.java),
            row.getObject("sale_date", LocalDate::class.java), row.getString("channel"), row.getInt("quantity"),
            Money.of(row.getBigDecimal("unit_price")), status, shipped, row.getInt("adjusted"), row.getInt("inspected"),
            row.getString("channel_id"), row.getBigDecimal("reference_price")?.let(Money::of),
        )
    }

    override fun page(plant: PlantId, search: SaleSearch?, cursor: String?): Page<Sale> {
        val after = pageCursor(cursor, 3) { listOf(LocalDate.parse(it[0]), LocalDateTime.parse(it[1]), UUID.fromString(it[2])) }
        val query = FilteredQuery("select * from product_sale where plant_id=?", plant.value)
        search?.let { query.andAll(it.condition(), it.values()) }
        val (sql, args) = query
            .andAll("(sale_date,created_at,request_id)<(?,?,?)", after)
            .page("sale_date desc,created_at desc,request_id desc", Page.SIZE + 1)
        val rows = db.query(sql, { row, n -> sale.mapRow(row, n) to row.getObject("created_at", LocalDateTime::class.java) }, *args)
        return Page.ofKeyed(rows) { sale, created -> listOf(sale.date, created, sale.id) }
    }

    /** A busca casa o canal (sem caixa nem acento) ou a data (nos dois formatos) com o texto, ou um dos produtos cujo nome casa. */
    private fun SaleSearch.condition() =
        "(${Search.like("channel")} or date_format(sale_date,'%Y-%m-%d') like ? or date_format(sale_date,'%d/%m/%Y') like ?" +
            products.joinToString("") { " or product_id=?" } + ")"

    private fun SaleSearch.values(): List<Any> = Search.contains(text).let { listOf(it, it, it) } + products

    override fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String> =
        db.authors("select id,display_actor from product_sale_author", plant, ids)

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

    /** As remessas com os totais; a inspeção estornada sai do inspecionado e segue na lista com a data do estorno. */
    override fun dispatches(plant: PlantId, id: UUID): List<SaleDispatch> {
        val inspections = inspections(plant, id)
        return db.query(
            """select d.id,d.event_date,d.quantity,d.recorded_at,
            coalesce(sum(case when e.kind='adjustment' then e.quantity end),0) as adjusted,
            coalesce(sum(case when e.kind='inspection' and r.inspection_id is null then e.quantity end),0) as inspected
            from sale_dispatch d left join sale_return_event e on e.plant_id=d.plant_id and e.sale_id=d.sale_id and e.dispatch_id=d.id
            left join sale_inspection_reversal r on r.plant_id=e.plant_id and r.sale_id=e.sale_id and r.dispatch_id=e.dispatch_id
                and r.inspection_kind=e.kind and r.inspection_id=e.id
            where d.plant_id=? and d.sale_id=? group by d.id,d.event_date,d.quantity,d.recorded_at
            order by d.event_date,d.recorded_at,d.id""",
            { row, _ ->
                val dispatch = row.getObject("id", UUID::class.java)
                SaleDispatch(
                    dispatch,
                    row.getObject("event_date", LocalDate::class.java),
                    row.getInt("quantity"),
                    row.getInt("adjusted"),
                    row.getInt("inspected"),
                    row.getObject("recorded_at", LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC),
                    inspections[dispatch].orEmpty(),
                )
            },
            plant.value,
            id,
        )
    }

    private fun inspections(plant: PlantId, sale: UUID): Map<UUID, List<Inspection>> = db.query(
        """select e.dispatch_id,e.id,e.event_date,e.quantity,e.damaged,e.reason,r.event_date as reversed_on
        from sale_return_event e left join sale_inspection_reversal r on r.plant_id=e.plant_id and r.sale_id=e.sale_id
            and r.dispatch_id=e.dispatch_id and r.inspection_kind=e.kind and r.inspection_id=e.id
        where e.plant_id=? and e.sale_id=? and e.kind='inspection' order by e.event_date,e.id""",
        { row, _ ->
            row.getObject("dispatch_id", UUID::class.java) to Inspection(
                row.getObject("id", UUID::class.java),
                row.getObject("event_date", LocalDate::class.java),
                row.getInt("quantity") - row.getInt("damaged"),
                row.getInt("damaged"),
                row.getString("reason"),
                row.getObject("reversed_on", LocalDate::class.java),
            )
        },
        plant.value,
        sale,
    ).groupBy({ it.first }, { it.second })

    override fun reversal(plant: PlantId, sale: UUID, dispatch: UUID, inspection: UUID): StoredReversal? = db.query(
        """select request_id,event_date,reason from sale_inspection_reversal
        where plant_id=? and sale_id=? and dispatch_id=? and inspection_id=?""",
        { row, _ ->
            StoredReversal(
                row.getObject("request_id", UUID::class.java),
                InspectionReversal(row.getObject("event_date", LocalDate::class.java), row.getString("reason")),
            )
        },
        plant.value,
        sale,
        dispatch,
        inspection,
    ).singleOrNull()

    /** Tira a inspeção do inspecionado da venda e grava o estorno; falso, sem gravar, se o inspecionado não a cobre. */
    override fun insertReversal(
        plant: PlantId,
        sale: UUID,
        dispatch: UUID,
        inspection: Inspection,
        key: UUID,
        reversal: InspectionReversal,
        actor: Actor,
    ): Boolean {
        val quantity = inspection.good + inspection.damaged
        val debited = db.update(
            "update product_sale set inspected=inspected-? where plant_id=? and request_id=? and inspected>=?",
            quantity,
            plant.value,
            sale,
            quantity,
        ) == 1
        if (debited) {
            db.update(
                """insert into sale_inspection_reversal(plant_id,sale_id,dispatch_id,inspection_id,request_id,event_date,reason,
                actor_subject,actor_issuer) values(?,?,?,?,?,?,?,?,?)""",
                plant.value, sale, dispatch, inspection.id, key, reversal.date, reversal.reason, actor.subject, actor.issuer,
            )
        }
        return debited
    }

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
