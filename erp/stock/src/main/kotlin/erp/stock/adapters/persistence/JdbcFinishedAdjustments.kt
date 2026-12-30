package erp.stock.adapters.persistence

import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.pageCursor
import erp.stock.application.FinishedAdjustments
import erp.stock.domain.FinishedAdjustment
import erp.stock.domain.FinishedAdjustmentEntry
import erp.stock.domain.StockTarget
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

/** O gatilho `finished_adjustment_into_stock` soma a diferença em `finished_stock.adjusted`, na mesma instrução (ADR 0055). */
@Repository
class JdbcFinishedAdjustments(private val db: JdbcTemplate) : FinishedAdjustments {
    override fun find(plant: PlantId, id: UUID): FinishedAdjustment? = db.query(
        "select request_id,product_id,previous,target from finished_adjustment where plant_id=? and request_id=?",
        { row, _ ->
            FinishedAdjustment(
                row.getObject("request_id", UUID::class.java),
                row.getObject("product_id", UUID::class.java),
                StockTarget(row.getLong("previous"), row.getLong("target")),
            )
        },
        plant.value,
        id,
    ).singleOrNull()

    override fun insert(plant: PlantId, adjustment: FinishedAdjustment, actor: Actor) {
        db.update(
            """insert into finished_adjustment(plant_id,request_id,product_id,previous,target,actor_issuer,actor_subject)
            values(?,?,?,?,?,?,?)""",
            plant.value,
            adjustment.id,
            adjustment.productId,
            adjustment.to.current,
            adjustment.to.target,
            actor.issuer,
            actor.subject,
        )
    }

    override fun page(plant: PlantId, product: UUID, cursor: String?): Page<FinishedAdjustmentEntry> {
        val before = pageCursor(cursor, 1) { it[0].toLong() } ?: Long.MAX_VALUE
        val rows = db.query(
            """select sequence_id,request_id,previous,target,occurred_at,display_actor from finished_adjustment_author
                where plant_id=? and product_id=? and sequence_id<? order by sequence_id desc limit ?""",
            { row, _ ->
                FinishedAdjustmentEntry(
                    row.getObject("request_id", UUID::class.java),
                    row.getLong("previous"),
                    row.getLong("target"),
                    row.getObject("occurred_at", LocalDateTime::class.java).utc(),
                    row.getString("display_actor"),
                ) to row.getLong("sequence_id")
            },
            plant.value,
            product,
            before,
            Page.SIZE + 1,
        )
        return Page.ofKeyed(rows) { _, sequence -> listOf(sequence) }
    }
}
