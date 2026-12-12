package erp.production.adapters.persistence

import erp.production.api.Consumption
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.application.KitReceiptRepository
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.application.RecountRepository
import erp.production.application.StageReports
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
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
            row.getObject("created_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC).toString(),
        )
    }

    override fun page(plant: PlantId, order: UUID?, state: RecountState?, cursor: String?): Page<StoredRecount> {
        val after = pageCursor(cursor, 2) { listOf(LocalDateTime.parse(it[0]), UUID.fromString(it[1])) }
        val (sql, args) = FilteredQuery("select * from kit_correction_author where plant_id=?", plant.value)
            .and("order_id=?", order)
            .and("state=?", state?.key)
            .andAll("(created_at,id)<(?,?)", after)
            .page("created_at desc,id desc", Page.SIZE + 1)
        val rows = db.query(sql, { row, n -> recount.mapRow(row, n) to row.getObject("created_at", LocalDateTime::class.java) }, *args)
        return Page.ofKeyed(rows) { stored, created -> listOf(created, stored.id) }
    }

    override fun find(plant: PlantId, order: UUID, id: UUID): StoredRecount? = db.query(
        "select * from kit_correction_author where plant_id=? and order_id=? and id=?",
        recount,
        plant.value,
        order,
        id,
    ).singleOrNull()

    override fun ofRevision(plant: PlantId, order: UUID, receipt: UUID, revision: Int): List<StoredRecount> = db.query(
        """select * from kit_correction_author where plant_id=? and order_id=? and receipt_id=? and revision=?
        order by created_at desc,id desc""",
        recount,
        plant.value,
        order,
        receipt,
        revision,
    )

    override fun insert(plant: PlantId, order: UUID, id: UUID, recount: KitRecount, actor: Actor) {
        db.update(
            """insert into kit_correction(plant_id,order_id,id,receipt_id,revision,prior,counted,reason,actor_subject,actor_issuer,state)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, order, id, recount.receiptId, recount.revision, recount.prior, recount.counted,
            recount.reason, actor.subject, actor.issuer, recount.state.key,
        )
    }

    override fun resolve(plant: PlantId, order: UUID, id: UUID, reason: String, actor: Actor, state: RecountState) {
        db.update(
            """update kit_correction set state=?,resolution=?,resolved_by=?,resolved_issuer=?,resolved_at=utc_timestamp(6)
            where plant_id=? and order_id=? and id=?""",
            state.key,
            reason,
            actor.subject,
            actor.issuer,
            plant.value,
            order,
            id,
        )
    }
}
