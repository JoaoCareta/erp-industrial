package erp.production.adapters.persistence

import erp.production.api.Consumption
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.application.KitReceiptRepository
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.application.ReceivedAt
import erp.production.application.RecountRepository
import erp.production.application.StageReports
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.plain
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcKitReceipts(private val db: JdbcTemplate) : KitReceiptRepository {
    override fun received(plant: PlantId, order: UUID): Int = db.one(
        "select coalesce(sum(effective_quantity),0) from finished_kit_receipt where plant_id=? and order_id=?",
        Int::class.java,
        plant.value,
        order,
    )

    override fun received(plant: PlantId, orders: Collection<UUID>): Map<UUID, Int> = orders.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select order_id,sum(effective_quantity) from finished_kit_receipt
                where plant_id=? and order_id in (${chunk.joinToString(",") { "?" }}) group by order_id""",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getInt(2) },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    override fun received(plant: PlantId): Map<UUID, Int> = db.query(
        "select order_id,sum(effective_quantity) from finished_kit_receipt where plant_id=? group by order_id",
        { row, _ -> row.getObject(1, UUID::class.java) to row.getInt(2) },
        plant.value,
    ).toMap()

    override fun between(plant: PlantId, start: Instant, end: Instant): List<ReceivedAt> = db.query(
        """select order_id,received_at,effective_quantity from finished_kit_receipt
            where plant_id=? and received_at>? and received_at<=? and effective_quantity>0""",
        { row, _ ->
            ReceivedAt(
                row.getObject("order_id", UUID::class.java),
                row.getObject("received_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC),
                row.getInt("effective_quantity"),
            )
        },
        plant.value,
        LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        LocalDateTime.ofInstant(end, ZoneOffset.UTC),
    )

    override fun quantityOf(plant: PlantId, order: UUID, request: UUID): Int? = db.queryForList(
        "select quantity from finished_kit_receipt where plant_id=? and order_id=? and request_id=?",
        Int::class.java,
        plant.value,
        order,
        request,
    ).singleOrNull()

    override fun insert(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) {
        db.update(
            """insert into finished_kit_receipt(plant_id,order_id,request_id,quantity,effective_quantity,actor_name,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",
            plant.value, order, request, quantity, quantity, actorName, actor.subject, actor.issuer,
        )
    }

    override fun finishedLost(plant: PlantId, order: UUID): Long = db.one(
        "select coalesce(sum(quantity),0) from finished_kit_loss where plant_id=? and order_id=?",
        Long::class.java,
        plant.value,
        order,
    )

    override fun lossOf(plant: PlantId, order: UUID, request: UUID): Int? = db.queryForList(
        "select quantity from finished_kit_loss where plant_id=? and order_id=? and request_id=?",
        Int::class.java,
        plant.value,
        order,
        request,
    ).singleOrNull()

    override fun insertLoss(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) {
        db.update(
            """insert into finished_kit_loss(plant_id,order_id,request_id,quantity,actor_name,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?)""",
            plant.value,
            order,
            request,
            quantity,
            actorName,
            actor.subject,
            actor.issuer,
        )
    }

    override fun lines(plant: PlantId, order: UUID): List<ReceiptRevision> = db.query(
        "select * from finished_kit_receipt_author where plant_id=? and order_id=? order by received_at,request_id",
        { row, _ ->
            ReceiptRevision(
                row.getObject("request_id", UUID::class.java),
                row.getInt("quantity"),
                row.getInt("effective_quantity"),
                row.getInt("revision"),
                row.getString("display_actor"),
                row.getObject("received_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC).toString(),
            )
        },
        plant.value,
        order,
    )

    override fun revise(plant: PlantId, order: UUID, receipt: UUID, effective: Int) {
        db.update(
            "update finished_kit_receipt set effective_quantity=?,revision=revision+1 where plant_id=? and order_id=? and request_id=?",
            effective,
            plant.value,
            order,
            receipt,
        )
    }
}
