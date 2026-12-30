package erp.production.adapters.persistence

import erp.production.application.OrderStage
import erp.production.application.RecordedStage
import erp.production.application.StageOutputRepository
import erp.production.application.StageOutputRow
import erp.productivity.api.OrderSheet
import erp.productivity.api.PersonReport
import erp.shared.kernel.FilteredQuery
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.StepTarget
import erp.shared.kernel.pageCursor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDateTime
import java.util.UUID

/**
 * O período acha os apontamentos pelo índice `(plant_id, occurred_at)`: a leitura cresce com o que ele cobre, não com a história.
 * Sem o índice, com 50 mil apontamentos num ano, uma semana levava 0,3 s (16/12/2026).
 * [output] lê a tabela, e não a visão `stage_report_author`: a junção das contas da visão levava o ano de 0,15 s para 16 s com
 * 2 mil contas (medido em 17/12/2026). A correção do tempo entra por subconsulta, a mesma da visão.
 */
@Repository
class JdbcStageOutput(private val db: JdbcTemplate) : StageOutputRepository {
    /** Os apontamentos `r` da fábrica num intervalo, sem os estornados. */
    private val live = """r.plant_id=? and r.occurred_at>=? and r.occurred_at<?
        and not exists(select 1 from production_report_reversal v
            where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)"""

    override fun output(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<StageOutputRow> = db.query(
        """select r.order_id,r.piece_index,r.step_index,o.product_id,o.version,r.quantity+r.excess as good,r.lost+r.excess_lost as lost,
            r.actor_subject,r.occurred_at,r.worked_minutes,r.worked_typed,
            (select f.minutes from production_report_worked_fix f where f.plant_id=r.plant_id and f.order_id=r.order_id
                and f.report_id=r.request_id order by f.sequence_id desc limit 1) as fixed_minutes
            from production_stage_report r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id where $live""",
        { row, _ ->
            StageOutputRow(
                row.orderStage(),
                OrderSheet(row.getObject("product_id", UUID::class.java), row.getInt("version")),
                row.getLong("good"),
                row.getLong("lost"),
                row.getString("actor_subject"),
                row.moment("occurred_at"),
                row.minutes("fixed_minutes") ?: row.minutes("worked_minutes"),
                row.getBoolean("worked_typed"),
            )
        },
        plant.value,
        start,
        end,
    )

    /** Tudo sai de um apontamento da etapa: a visão abre o roteiro da OS uma vez por etapa, e só a do produto não tem peça. */
    override fun stages(
        plant: PlantId,
        start: LocalDateTime,
        end: LocalDateTime,
        person: String?,
    ): Map<OrderStage, RecordedStage> = db.query(
        """select d.order_id,d.piece_index,d.step_index,coalesce(n.stage,'') as stage,n.sector_id,
            n.piece_name is null as product
            from (select r.plant_id,r.order_id,r.piece_index,r.step_index,min(r.request_id) as request_id
                from production_stage_report r where $live and r.actor_subject=coalesce(?,r.actor_subject)
                group by r.plant_id,r.order_id,r.piece_index,r.step_index) d
            join production_stage_name n on n.plant_id=d.plant_id and n.order_id=d.order_id and n.request_id=d.request_id""",
        { row, _ ->
            val stage = row.orderStage()
            val target = if (row.getBoolean("product")) StepTarget.Product(stage.stepIndex) else stage.ofPiece()
            stage to RecordedStage(row.getString("stage"), row.getString("sector_id"), target)
        },
        plant.value,
        start,
        end,
        person,
    ).toMap()

    /** A visão junta a conta só no último apontamento de cada pessoa: em todos, a leitura de um ano levava o dobro do tempo. */
    override fun names(plant: PlantId, start: LocalDateTime, end: LocalDateTime): Map<String, String> = db.query(
        """select a.actor_subject,a.display_actor from stage_report_author a
            join (select max(r.sequence_id) as sequence_id from production_stage_report r where $live group by r.actor_subject) d
            on d.sequence_id=a.sequence_id""",
        { row, _ -> row.getString("actor_subject") to row.getString("display_actor") },
        plant.value,
        start,
        end,
    ).toMap()

    /** As etapas vão em lotes, e cada lote traz até uma página: as mais recentes de todos são a página. */
    override fun page(
        plant: PlantId,
        person: String,
        start: LocalDateTime,
        end: LocalDateTime,
        only: Set<OrderStage>?,
        cursor: String?,
    ): Page<PersonReport> {
        val before = pageCursor(cursor, 1) { (sequence) -> sequence.toLong() }
        val batches = only?.chunked(IN_CHUNK / 3) ?: listOf(null)
        val rows = batches.flatMap { newest(plant, person, start, end, it, before) }.sortedByDescending { (_, sequence) -> sequence }
        return Page.ofKeyed(rows.take(Page.SIZE + 1)) { _, sequence -> listOf(sequence) }
    }

    /** O corte vem antes de juntar a OS e a etapa: a visão abre o roteiro só nas linhas que saem. */
    private fun newest(
        plant: PlantId,
        person: String,
        start: LocalDateTime,
        end: LocalDateTime,
        only: List<OrderStage>?,
        before: Long?,
    ): List<Pair<PersonReport, Long>> {
        val (page, args) = FilteredQuery(
            """select r.plant_id,r.order_id,r.request_id,r.sequence_id,r.occurred_at,r.quantity+r.excess as good,
                r.lost+r.excess_lost as lost,r.started_at,r.worked_minutes,r.worked_typed,r.fixed_minutes
                from stage_report_author r where $live""",
            plant.value,
            start,
            end,
        ).and("r.actor_subject=?", person)
            .andAll(
                "(r.order_id,r.piece_index,r.step_index) in (${only.orEmpty().joinToString { "(?,?,?)" }})",
                only?.flatMap { listOf(it.order, it.pieceIndex, it.stepIndex) },
            )
            .and("r.sequence_id<?", before)
            .page("r.sequence_id desc", Page.SIZE + 1)
        return db.query(
            """select d.*,coalesce(n.piece_name,o.product_name) as piece,coalesce(n.stage,'') as stage,n.sector_id from ($page) d
                join production_order o on o.plant_id=d.plant_id and o.id=d.order_id
                join production_stage_name n on n.plant_id=d.plant_id and n.order_id=d.order_id and n.request_id=d.request_id
                order by d.sequence_id desc""",
            { row, _ ->
                PersonReport(
                    row.getObject("request_id", UUID::class.java),
                    row.moment("occurred_at"),
                    row.getString("piece"),
                    row.getString("stage"),
                    row.getString("sector_id"),
                    row.getLong("good"),
                    row.getLong("lost"),
                    row.instant("started_at"),
                    row.minutes("fixed_minutes") ?: row.minutes("worked_minutes"),
                    row.getBoolean("worked_typed"),
                    row.minutes("fixed_minutes") != null,
                ) to row.getLong("sequence_id")
            },
            *args,
        )
    }

    private fun OrderStage.ofPiece() = StepTarget.Piece(pieceIndex, stepIndex)

    private fun ResultSet.orderStage() = OrderStage(getObject("order_id", UUID::class.java), getInt("piece_index"), getInt("step_index"))
}
