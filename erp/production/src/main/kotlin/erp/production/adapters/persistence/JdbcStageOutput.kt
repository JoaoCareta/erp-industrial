package erp.production.adapters.persistence

import erp.production.application.StageOutputRepository
import erp.production.application.StageOutputRow
import erp.productivity.api.OrderSheet
import erp.productivity.api.StageKey
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

/** ponytail: percorre os apontamentos da fábrica; com centenas de milhares deles, criar o índice `(plant_id, occurred_at)`. */
@Repository
class JdbcStageOutput(private val db: JdbcTemplate) : StageOutputRepository {
    private val live = """from production_stage_report r where r.plant_id=? and r.occurred_at>=? and r.occurred_at<?
        and not exists(select 1 from production_report_reversal v
            where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)"""

    /** O nome e o setor da etapa saem de um apontamento do grupo: a visão abre o roteiro da OS uma vez por etapa. */
    override fun output(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<StageOutputRow> = db.query(
        """select o.product_id,o.version,d.piece_index,d.step_index,coalesce(n.stage,'') as stage,n.sector_id,d.good,d.lost
            from (select r.plant_id,r.order_id,r.piece_index,r.step_index,min(r.request_id) as request_id,
                sum(r.quantity+r.excess) as good,sum(r.lost+r.excess_lost) as lost
                $live group by r.plant_id,r.order_id,r.piece_index,r.step_index) d
            join production_order o on o.plant_id=d.plant_id and o.id=d.order_id
            join production_stage_name n on n.plant_id=d.plant_id and n.order_id=d.order_id and n.request_id=d.request_id""",
        { row, _ ->
            val sheet = OrderSheet(row.getObject("product_id", UUID::class.java), row.getInt("version"))
            StageOutputRow(
                StageKey(sheet, row.getInt("piece_index"), row.getInt("step_index")),
                row.getString("stage"),
                row.getString("sector_id"),
                row.getLong("good"),
                row.getLong("lost"),
            )
        },
        plant.value,
        start,
        end,
    )

    override fun activeQuarters(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<LocalDateTime> = db.query(
        "select distinct timestampdiff(second,?,r.occurred_at) div ? as quarter $live",
        { row, _ -> row.getLong("quarter") },
        start,
        QUARTER_SECONDS,
        plant.value,
        start,
        end,
    ).map { start.plusSeconds(it * QUARTER_SECONDS) }

    private companion object {
        const val QUARTER_SECONDS = 900L
    }
}
