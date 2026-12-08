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
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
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
class JdbcStageReports(private val db: JdbcTemplate) : StageReports {
    private fun report(row: ResultSet) = StageReport(
        row.getObject("request_id", UUID::class.java),
        row.getInt("piece_index"),
        row.getInt("step_index"),
        row.getInt("quantity"),
        row.getObject("material_id", UUID::class.java)?.let { Consumption(it, Quantity.of(row.getBigDecimal("consumed"))) },
        row.getString("display_actor"),
        row.moment("occurred_at"),
        row.getInt("lost"),
    )

    override fun forOrder(plant: PlantId, order: UUID): List<StageReport> = db.query(
        "select * from stage_report_author where plant_id=? and order_id=? order by sequence_id desc",
        { row, _ -> report(row) },
        plant.value,
        order,
    )

    override fun forOpenOrders(plant: PlantId): Map<UUID, List<StageReport>> = db.query(
        """select r.* from stage_report_author r join production_order o
            on o.plant_id=r.plant_id and o.id=r.order_id where r.plant_id=? and o.released_at is not null
            and o.closed_at is null order by r.sequence_id desc""",
        { row, _ -> row.getObject("order_id", UUID::class.java) to report(row) },
        plant.value,
    ).groupBy({ it.first }, { it.second })

    override fun adjusted(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select order_id,material_id,sum(consumed) from production_stage_report
                    where plant_id=? and material_id is not null and order_id in (${chunk.joinToString(",") { "?" }})
                    group by order_id,material_id""",
                { row, _ ->
                    Triple(row.getObject(1, UUID::class.java), row.getObject(2, UUID::class.java), Quantity.of(row.getBigDecimal(3)))
                },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }) { it.second to it.third }.mapValues { (_, rows) -> rows.toMap() }

    override fun recent(plant: PlantId, limit: Int): List<StageReportEntry> = db.query(
        """select r.*,o.plant_number as number,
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

    override fun assemblyProgress(plant: PlantId): List<StepTotal> = db.query(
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
        plant.value,
    )

    override fun stageNames(plant: PlantId, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, String> {
        val wanted = reports.toSet()
        return wanted.map { it.second }.distinct().chunked(IN_CHUNK).flatMap { requests ->
            db.query(
                """select r.order_id,r.request_id,json_unquote(json_extract(o.pieces,
                concat('${'$'}[',r.piece_index,'].steps[',r.step_index,']'))) as stage from production_stage_report r
                join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
                where r.plant_id=? and r.request_id in (${requests.joinToString(",") { "?" }})""",
                { row, _ ->
                    (row.getObject("order_id", UUID::class.java) to row.getObject("request_id", UUID::class.java)) to row.getString("stage")
                },
                plant.value,
                *requests.toTypedArray(),
            )
        }.filter { it.first in wanted && it.second != null }.toMap()
    }

    override fun insert(
        plant: PlantId,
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
            plant.value, order, request, command.pieceIndex, command.stepIndex, command.quantity, command.lost,
            command.consumption?.materialId, command.consumption?.quantity?.value, actorName, actor.issuer,
            actor.subject, at,
        )
    }
}
