package erp.production.adapters.persistence

import erp.access.api.PlantAccess
import erp.production.api.Consumption
import erp.production.api.ExcessDestination
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageRef
import erp.production.api.StageReport
import erp.production.application.KitReceiptRepository
import erp.production.application.NewOrder
import erp.production.application.OrderRepository
import erp.production.application.RecountRepository
import erp.production.application.StageReportEntry
import erp.production.application.StageReports
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.ReportMaterial
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.production.domain.Worked
import erp.shared.kernel.Actor
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.stored
import org.springframework.dao.DuplicateKeyException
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
    private fun report(row: ResultSet, used: Map<UUID, List<ReportMaterial>>): StageReport {
        val request = row.getObject("request_id", UUID::class.java)
        return StageReport(
            request,
            row.getInt("piece_index"),
            row.getInt("step_index"),
            row.getInt("quantity"),
            used[request].orEmpty().map { Consumption(it.materialId, it.actual) },
            row.getString("display_actor"),
            row.moment("occurred_at"),
            row.getInt("lost"),
            row.getBoolean("reversed"),
            row.getInt("excess"),
            row.getInt("excess_lost"),
            row.getString("excess_to")?.let { stored<ExcessDestination>(it) },
            row.instant("started_at"),
            row.minutes("fixed_minutes") ?: row.minutes("worked_minutes"),
            row.getBoolean("worked_typed"),
            row.minutes("fixed_minutes") != null,
        )
    }

    /** Condição SQL do apontamento [alias] ainda não estornado: as somas no banco deixam o estornado de fora. */
    private fun live(alias: String) = "not exists(select 1 from production_report_reversal v where v.plant_id=$alias.plant_id " +
        "and v.order_id=$alias.order_id and v.report_id=$alias.request_id)"

    private fun material(row: ResultSet) = row.getObject("request_id", UUID::class.java) to row.reportMaterial()

    /** Os materiais lidos de [sql], por chave de apontamento. */
    private fun materials(sql: String, vararg args: Any): Map<UUID, List<ReportMaterial>> =
        db.query(sql, { row, _ -> material(row) }, *args).groupBy({ it.first }, { it.second })

    override fun materials(plant: PlantId, order: UUID): Map<UUID, List<ReportMaterial>> = materials(
        "select * from production_report_material where plant_id=? and order_id=? order by request_id,material_id",
        plant.value,
        order,
    )

    override fun forOrder(plant: PlantId, order: UUID, used: Map<UUID, List<ReportMaterial>>): List<StageReport> = db.query(
        "select * from stage_report_author where plant_id=? and order_id=? order by sequence_id desc",
        { row, _ -> report(row, used) },
        plant.value,
        order,
    )

    override fun forOpenOrders(plant: PlantId): Map<UUID, List<StageReport>> {
        val used = materials(
            """select m.* from production_report_material m join production_order o on o.plant_id=m.plant_id and o.id=m.order_id
                where m.plant_id=? and o.released_at is not null and o.closed_at is null order by m.request_id,m.material_id""",
            plant.value,
        )
        return db.query(
            """select r.* from stage_report_author r join production_order o
            on o.plant_id=r.plant_id and o.id=r.order_id where r.plant_id=? and o.released_at is not null
            and o.closed_at is null order by r.sequence_id desc""",
            { row, _ -> row.getObject("order_id", UUID::class.java) to report(row, used) },
            plant.value,
        ).groupBy({ it.first }, { it.second })
    }

    override fun adjusted(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            val marks = chunk.joinToString(",") { "?" }
            db.query(
                """select order_id,material_id,sum(amount) from (
                    select order_id,material_id,consumed as amount from production_stage_report r
                    where plant_id=? and material_id is not null and order_id in ($marks) and ${live("r")}
                    union all select order_id,material_id,actual-planned from production_report_material r
                    where plant_id=? and order_id in ($marks) and ${live("r")}) adjusted group by order_id,material_id""",
                { row, _ ->
                    Triple(row.getObject(1, UUID::class.java), row.getObject(2, UUID::class.java), Quantity.of(row.getBigDecimal(3)))
                },
                plant.value,
                *chunk.toTypedArray(),
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }) { it.second to it.third }.mapValues { (_, rows) -> rows.toMap() }

    override fun recent(plant: PlantId, limit: Int): List<StageReportEntry> {
        val used = materials(
            """select m.* from production_report_material m join (select plant_id,order_id,request_id from production_stage_report
                where plant_id=? order by sequence_id desc limit ?) r
                on r.plant_id=m.plant_id and r.order_id=m.order_id and r.request_id=m.request_id order by m.request_id,m.material_id""",
            plant.value,
            limit,
        )
        return db.query(
            """select r.*,o.plant_number as number,
                coalesce(n.piece_name,o.product_name) as piece_name,coalesce(n.stage,'') as stage
                from stage_report_author r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
                join production_stage_name n on n.plant_id=r.plant_id and n.order_id=r.order_id and n.request_id=r.request_id
                where r.plant_id=? order by r.sequence_id desc limit ?""",
            { row, _ ->
                val r = report(row, used)
                StageReportEntry(
                    row.getObject("order_id", UUID::class.java), r.requestId, row.getLong("number"), row.getString("piece_name"),
                    row.getString("stage"), r.quantity, r.lost, r.consumption, r.actor.orEmpty(), r.occurredAt, r.reversed,
                    r.excess, r.excessLost, r.excessTo, r.startedAt, r.workedMinutes, r.workedTyped, r.workedFixed,
                )
            },
            plant.value,
            limit,
        )
    }

    override fun assemblyProgress(plant: PlantId): List<StepTotal> = db.query(
        """select r.order_id,r.piece_index,r.step_index,sum(r.quantity) as amount,sum(r.lost) as lost from production_stage_report r
            join production_order o on o.id=r.order_id and o.plant_id=r.plant_id where r.plant_id=? and o.stock_output is null
            and ${live("r")} group by r.order_id,r.piece_index,r.step_index""",
        { row, _ ->
            StepTotal(
                row.getObject("order_id", UUID::class.java),
                row.getInt("piece_index"),
                row.getInt("step_index"),
                row.getLong("amount"),
                row.getLong("lost"),
            )
        },
        plant.value,
    )

    override fun stageNames(plant: PlantId, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, StageRef> {
        val wanted = reports.toSet()
        return wanted.map { it.second }.distinct().chunked(IN_CHUNK).flatMap { requests ->
            val marks = requests.joinToString(",") { "?" }
            db.query(
                """select order_id,request_id,stage,sector_id from production_stage_name where plant_id=? and request_id in ($marks)
                union all select v.order_id,v.request_id,n.stage,n.sector_id from production_report_reversal v
                join production_stage_name n on n.plant_id=v.plant_id and n.order_id=v.order_id and n.request_id=v.report_id
                where v.plant_id=? and v.request_id in ($marks)""",
                { row, _ ->
                    val stage = row.getString("stage")?.let { StageRef(it, row.getString("sector_id")) }
                    (row.getObject("order_id", UUID::class.java) to row.getObject("request_id", UUID::class.java)) to stage
                },
                plant.value,
                *requests.toTypedArray(),
                plant.value,
                *requests.toTypedArray(),
            )
        }.mapNotNull { (key, stage) -> stage?.let { key to it } }.filter { it.first in wanted }.toMap()
    }

    override fun reversals(plant: PlantId, order: UUID): Map<UUID, UUID> = db.query(
        "select request_id,report_id from production_report_reversal where plant_id=? and order_id=?",
        { row, _ -> row.getObject("request_id", UUID::class.java) to row.getObject("report_id", UUID::class.java) },
        plant.value,
        order,
    ).toMap()

    override fun reverse(plant: PlantId, order: UUID, request: UUID, report: UUID, actor: Actor, actorName: String, at: LocalDateTime) {
        db.update(
            """insert into production_report_reversal(plant_id, order_id, request_id, report_id, actor_name, actor_issuer, actor_subject,
            occurred_at) values(?,?,?,?,?,?,?,?)""",
            plant.value, order, request, report, actorName, actor.issuer, actor.subject, at,
        )
    }

    override fun insert(
        access: PlantAccess,
        order: UUID,
        request: UUID,
        command: StageCommand,
        materials: List<ReportMaterial>,
        at: LocalDateTime,
        worked: Worked?,
    ) {
        val plant = access.plant
        db.update(
            """insert into production_stage_report(plant_id, order_id, request_id, piece_index, step_index, quantity, lost,
            excess, excess_lost, excess_to, actor_name, actor_issuer, actor_subject, occurred_at, started_at, worked_minutes,
            worked_typed) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, order, request, command.pieceIndex, command.stepIndex, command.quantity, command.lost,
            command.excess, command.excessLost, command.excessTo?.key, access.actorName, access.actor.issuer, access.actor.subject, at,
            worked?.startedAt, worked?.minutes, worked?.typed ?: false,
        )
        db.batchUpdate(
            """insert into production_report_material(plant_id, order_id, request_id, material_id, planned, actual, unit_cost)
            values(?,?,?,?,?,?,?)""",
            materials.map {
                arrayOf<Any?>(plant.value, order, request, it.materialId, it.planned.value, it.actual.value, it.unitCost?.amount)
            },
        )
    }

    override fun correct(access: PlantAccess, order: UUID, request: UUID, report: UUID, minutes: Long, at: LocalDateTime): Boolean = try {
        db.update(
            """insert into production_report_worked_fix(plant_id, order_id, request_id, report_id, minutes, actor_name, actor_issuer,
            actor_subject, occurred_at) values(?,?,?,?,?,?,?,?,?)""",
            access.plant.value, order, request, report, minutes, access.actorName, access.actor.issuer, access.actor.subject, at,
        )
        true
    } catch (_: DuplicateKeyException) {
        false
    }
}
