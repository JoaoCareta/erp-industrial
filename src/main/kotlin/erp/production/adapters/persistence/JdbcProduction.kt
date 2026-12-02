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
import erp.shared.kernel.PlantId
import erp.shared.kernel.plain
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

private const val CHUNK = 500

private fun ResultSet.instant(column: String) = getObject(column, LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC)

@Repository
class JdbcOrders(private val db: JdbcTemplate, private val json: ObjectMapper) : OrderRepository {
    private val order = RowMapper { row, _ ->
        ProductionOrder(
            row.getObject("id", UUID::class.java), row.getLong("number"), row.getObject("product_id", UUID::class.java),
            row.getString("product_code"), row.getString("product_name"), row.getInt("version"), row.getInt("quantity"),
            checkNotNull(row.instant("created_at")), row.instant("released_at"),
            json.readValue<List<OrderPiece>>(row.getString("pieces")), json.readValue<List<OrderMaterial>>(row.getString("materials")),
            row.instant("closed_at"), row.getString("closure_reason"),
            row.getString("stock_output")?.let {
                json.readValue<OrderOutput>(it)
            },
        )
    }

    override fun list(plant: String): List<ProductionOrder> =
        db.query("select * from production_order where plant_id=? order by number desc", order, plant)

    override fun released(plant: String): List<ProductionOrder> = db.query(
        "select * from production_order where plant_id=? and released_at is not null and closed_at is null order by number desc",
        order,
        plant,
    )

    override fun assemblyOrders(plant: String): List<ProductionOrder> =
        db.query("select * from production_order where plant_id=? and released_at is not null and stock_output is null", order, plant)

    override fun find(plant: String, id: UUID, lock: Boolean): ProductionOrder? = db.query(
        "select * from production_order where plant_id=? and id=?" + if (lock) " for update" else "",
        order,
        plant,
        id,
    ).singleOrNull()

    override fun insertIfAbsent(order: NewOrder) = with(order) {
        db.update(
            """insert into production_order(plant_id,id,product_id,version,quantity,product_code,product_name,
            materials,pieces,created_by,created_issuer,stock_output) values(?,?,?,?,?,?,?,?,?,?,?,?)
            on duplicate key update id=values(id)""",
            plant, id, productId, version, quantity, productCode, productName,
            json.writeValueAsString(materials), json.writeValueAsString(pieces), actor.subject, actor.issuer,
            output?.let(json::writeValueAsString),
        )
        Unit
    }

    override fun markReleased(plant: String, id: UUID, actor: Actor) {
        db.update(
            "update production_order set released_at=utc_timestamp(6),released_by=?,released_issuer=? where plant_id=? and id=?",
            actor.subject,
            actor.issuer,
            plant,
            id,
        )
    }

    override fun markClosed(plant: String, id: UUID, actor: Actor, reason: String) {
        db.update(
            """update production_order set closed_at=utc_timestamp(6),closed_by=?,closed_issuer=?,closure_reason=?
            where plant_id=? and id=?""",
            actor.subject,
            actor.issuer,
            reason,
            plant,
            id,
        )
    }
}

@Repository
class JdbcStageReports(private val db: JdbcTemplate) : StageReports {
    private fun report(row: ResultSet) = StageReport(
        row.getObject("request_id", UUID::class.java),
        row.getInt("piece_index"),
        row.getInt("step_index"),
        row.getInt("quantity"),
        row.getObject("material_id", UUID::class.java)?.let { Consumption(it, row.getBigDecimal("consumed").plain()) },
        row.getString("display_actor"),
        checkNotNull(row.instant("occurred_at")),
        row.getInt("lost"),
    )

    override fun forOrder(plant: String, order: UUID): List<StageReport> = db.query(
        "select * from stage_report_author where plant_id=? and order_id=? order by sequence_id desc",
        { row, _ -> report(row) },
        plant,
        order,
    )

    override fun forOpenOrders(plant: String): Map<UUID, List<StageReport>> = db.query(
        """select r.* from stage_report_author r join production_order o
            on o.plant_id=r.plant_id and o.id=r.order_id where r.plant_id=? and o.released_at is not null
            and o.closed_at is null order by r.sequence_id desc""",
        { row, _ -> row.getObject("order_id", UUID::class.java) to report(row) },
        plant,
    ).groupBy({ it.first }, { it.second })

    override fun recent(plant: PlantId, limit: Int): List<StageReportEntry> = db.query(
        """select r.*,o.number,
            coalesce(json_unquote(json_extract(o.pieces,concat('${'$'}[',r.piece_index,'].name'))),'') as piece_name,
            coalesce(json_unquote(json_extract(o.pieces,concat('${'$'}[',r.piece_index,'].steps[',r.step_index,']'))),'') as stage
            from stage_report_author r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
            where r.plant_id=? order by r.sequence_id desc limit ?""",
        { row, _ ->
            val r = report(row)
            StageReportEntry(
                row.getObject("order_id", UUID::class.java), row.getLong("number"), row.getString("piece_name"),
                row.getString("stage"), r.quantity, r.lost, r.consumption, r.actor.orEmpty(), r.occurredAt,
            )
        },
        plant.value,
        limit,
    )

    override fun assemblyProgress(plant: String): List<StepTotal> = db.query(
        """select r.order_id,r.piece_index,r.step_index,sum(r.quantity) as amount from production_stage_report r
            join production_order o on o.id=r.order_id and o.plant_id=r.plant_id where r.plant_id=? and o.stock_output is null
            group by r.order_id,r.piece_index,r.step_index""",
        { row, _ ->
            StepTotal(
                row.getObject("order_id", UUID::class.java),
                row.getInt("piece_index"),
                row.getInt("step_index"),
                row.getLong("amount"),
            )
        },
        plant,
    )

    override fun stageNames(plant: String, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, String> {
        val wanted = reports.toSet()
        return wanted.map { it.second }.distinct().chunked(CHUNK).flatMap { requests ->
            db.query(
                """select r.order_id,r.request_id,json_unquote(json_extract(o.pieces,
                concat('${'$'}[',r.piece_index,'].steps[',r.step_index,']'))) as stage from production_stage_report r
                join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
                where r.plant_id=? and r.request_id in (${requests.joinToString(",") { "?" }})""",
                { row, _ ->
                    (row.getObject("order_id", UUID::class.java) to row.getObject("request_id", UUID::class.java)) to row.getString("stage")
                },
                plant,
                *requests.toTypedArray(),
            )
        }.filter { it.first in wanted && it.second != null }.toMap()
    }

    override fun insert(
        plant: String,
        order: UUID,
        request: UUID,
        command: StageCommand,
        actor: Actor,
        actorName: String,
        at: LocalDateTime,
    ) {
        db.update(
            """insert into production_stage_report(plant_id, order_id, request_id, piece_index, step_index,
            quantity, lost, material_id, consumed, actor_name, actor_issuer, actor_subject, occurred_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant, order, request, command.pieceIndex, command.stepIndex, command.quantity, command.lost,
            command.consumption?.materialId, command.consumption?.quantity?.toBigDecimal(), actorName, actor.issuer,
            actor.subject, at,
        )
    }
}

@Repository
class JdbcKitReceipts(private val db: JdbcTemplate) : KitReceiptRepository {
    override fun received(plant: String, order: UUID): Int = checkNotNull(
        db.queryForObject(
            "select coalesce(sum(effective_quantity),0) from finished_kit_receipt where plant_id=? and order_id=?",
            Int::class.java,
            plant,
            order,
        ),
    )

    override fun quantityOf(plant: String, order: UUID, request: UUID): Int? = db.queryForList(
        "select quantity from finished_kit_receipt where plant_id=? and order_id=? and request_id=?",
        Int::class.java,
        plant,
        order,
        request,
    ).singleOrNull()

    override fun insert(plant: String, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) {
        db.update(
            """insert into finished_kit_receipt(plant_id,order_id,request_id,quantity,effective_quantity,actor_name,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",
            plant, order, request, quantity, quantity, actorName, actor.subject, actor.issuer,
        )
    }

    override fun lines(plant: String, order: UUID): List<ReceiptRevision> = db.query(
        "select * from finished_kit_receipt where plant_id=? and order_id=? order by received_at,request_id",
        { row, _ ->
            ReceiptRevision(
                row.getObject("request_id", UUID::class.java),
                row.getInt("quantity"),
                row.getInt("effective_quantity"),
                row.getInt("revision"),
            )
        },
        plant,
        order,
    )

    override fun revise(plant: String, order: UUID, receipt: UUID, effective: Int) {
        db.update(
            "update finished_kit_receipt set effective_quantity=?,revision=revision+1 where plant_id=? and order_id=? and request_id=?",
            effective,
            plant,
            order,
            receipt,
        )
    }
}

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
                RecountState.valueOf(row.getString("state")),
                row.getString("resolution"),
            ),
            row.getString("display_actor"),
            row.getString("created_at"),
        )
    }

    override fun all(plant: String): List<StoredRecount> =
        db.query("select * from kit_correction_author where plant_id=? order by created_at desc,id", recount, plant)

    override fun find(plant: String, order: UUID, id: UUID): StoredRecount? =
        db.query("select * from kit_correction_author where plant_id=? and order_id=? and id=?", recount, plant, order, id).singleOrNull()

    override fun insert(plant: String, order: UUID, id: UUID, recount: KitRecount, actor: Actor) {
        db.update(
            """insert into kit_correction(plant_id,order_id,id,receipt_id,revision,prior,counted,reason,actor_subject,actor_issuer,state)
            values(?,?,?,?,?,?,?,?,?,?,?)""",
            plant, order, id, recount.receiptId, recount.revision, recount.prior, recount.counted,
            recount.reason, actor.subject, actor.issuer, recount.state.name,
        )
    }

    override fun resolve(plant: String, order: UUID, id: UUID, reason: String, actor: Actor) {
        db.update(
            """update kit_correction set state='applied',resolution=?,resolved_by=?,resolved_issuer=?,resolved_at=utc_timestamp(6)
            where plant_id=? and order_id=? and id=?""",
            reason,
            actor.subject,
            actor.issuer,
            plant,
            order,
            id,
        )
    }
}
