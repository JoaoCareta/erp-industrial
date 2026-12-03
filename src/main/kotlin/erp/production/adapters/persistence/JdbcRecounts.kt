package erp.production.adapters.persistence

import erp.production.api.Consumption
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.api.StageReportEntry
import erp.production.application.KitReceiptRepository
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.application.RecountRepository
import erp.production.application.StageReports
import erp.production.application.StepTotal
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.pageCursor
import erp.shared.kernel.plain
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcRecounts(private val db: JdbcTemplate) : RecountRepository {
    private val recount = RowMapper { row, _ ->
        StoredRecount(
            row.getObject("id", UUID::class.java),
            row.getObject("order_id", UUID::class.java),
            KitRecount(
                row.getObject("receipt_id", UUID::class.java),
                row.getInt("revision"),
                row.getInt("prior"),
                row.getInt("counted"),
                row.getString("reason"),
                stored<RecountState>(row.getString("state")),
                row.getString("resolution"),
            ),
            row.getString("display_actor"),
            row.getString("created_at"),
        )
    }

    override fun page(plant: PlantId, order: UUID?, state: RecountState?, cursor: String?): Page<StoredRecount> {
        val after = pageCursor(cursor, 2) { listOf(LocalDateTime.parse(it[0]), UUID.fromString(it[1])) }
        val sql = StringBuilder("select * from kit_correction_author where plant_id=?")
        val args = mutableListOf<Any>(plant.value)
        if (order != null) {
            sql.append(" and order_id=?")
            args.add(order)
        }
        if (state != null) {
            sql.append(" and state=?")
            args.add(state.key)
        }
        if (after != null) {
            sql.append(" and (created_at,id)<(?,?)")
            args.addAll(after)
        }
        sql.append(" order by created_at desc,id desc limit ?")
        args.add(Page.SIZE + 1)
        val rows = db.query(
            sql.toString(),
            { row, n -> recount.mapRow(row, n)!! to row.getObject("created_at", LocalDateTime::class.java) },
            *args.toTypedArray(),
        )
        return Page.of(rows) { (stored, created) -> listOf(created, stored.id) }.map { page -> page.map { it.first } }
    }

    override fun find(plant: PlantId, order: UUID, id: UUID): StoredRecount? = db.query(
        "select * from kit_correction_author where plant_id=? and order_id=? and id=?",
        recount,
        plant.value,
        order,
        id,
    ).singleOrNull()

    override fun insert(plant: PlantId, order: UUID, id: UUID, recount: KitRecount, actor: Actor) {
        db.update(
            """insert into kit_correction(plant_id,order_id,id,receipt_id,revision,prior,counted,reason,actor_subject,actor_issuer,state)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, order, id, recount.receiptId, recount.revision, recount.prior, recount.counted,
            recount.reason, actor.subject, actor.issuer, recount.state.key,
        )
    }

    override fun resolve(plant: PlantId, order: UUID, id: UUID, reason: String, actor: Actor) {
        db.update(
            """update kit_correction set state='applied',resolution=?,resolved_by=?,resolved_issuer=?,resolved_at=utc_timestamp(6)
            where plant_id=? and order_id=? and id=?""",
            reason,
            actor.subject,
            actor.issuer,
            plant.value,
            order,
            id,
        )
    }
}
