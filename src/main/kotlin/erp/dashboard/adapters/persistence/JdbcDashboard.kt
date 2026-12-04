package erp.dashboard.adapters.persistence

import erp.dashboard.application.ManagementEntry
import erp.dashboard.application.ManagementLedger
import erp.dashboard.application.ShiftEventLog
import erp.dashboard.application.ShiftEventRow
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.ShiftEventKind
import erp.dashboard.domain.ShiftPeriod
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Consultas do Painel em no máximo [REPORT_SLOTS] conexões ao mesmo tempo, cada uma com até [REPORT_SECONDS] s: o restante
 * do pool fica sempre livre para a operação. Quem não consegue vaga em [REPORT_WAIT_SECONDS] s recebe 503 e tenta de novo.
 */
internal class ReportGate(slots: Int, private val waitSeconds: Long) {
    private val slots = Semaphore(slots, true)

    fun <T> run(query: () -> T): T {
        if (!slots.tryAcquire(waitSeconds, TimeUnit.SECONDS)) throw DomainError.Unavailable("Painel ocupado; tente de novo em instantes")
        try {
            return query()
        } finally {
            slots.release()
        }
    }
}

internal const val REPORT_SLOTS = 3
private const val REPORT_SECONDS = 10
private const val REPORT_WAIT_SECONDS = 10L
private const val LIMITED = "set statement max_statement_time=$REPORT_SECONDS for "

/** Lê as visões `shift_event` e `management_posting`, que são o modelo de leitura do Painel. */
@Repository
class JdbcDashboard(private val db: JdbcTemplate, private val named: NamedParameterJdbcTemplate) :
    ShiftEventLog,
    ManagementLedger {
    private val gate = ReportGate(REPORT_SLOTS, REPORT_WAIT_SECONDS)

    override fun events(plant: PlantId, actions: Set<String>, period: ShiftPeriod) = query(plant, "grant_name", actions, period)

    override fun eventsOfKinds(plant: PlantId, kinds: Set<ShiftEventKind>, period: ShiftPeriod) =
        query(plant, "kind", kinds.map { it.key }.toSet(), period)

    /** [column] é um nome fixo deste adaptador, nunca um valor do pedido. */
    private fun query(plant: PlantId, column: String, values: Set<String>, period: ShiftPeriod): List<ShiftEventRow> {
        if (values.isEmpty()) return emptyList()
        val params = mapOf(
            "plant" to plant.value,
            "values" to values,
            "from" to period.from,
            "until" to period.until,
            "start" to period.start,
            "end" to period.end,
        )
        val sql = LIMITED +
            """select * from shift_event where plant_id=:plant and $column in (:values)
            and ((commercial_date is not null and commercial_date between :from and :until) or
            (commercial_date is null and occurred_at>=:start and occurred_at<:end)) order by occurred_at desc,source_id"""
        return gate.run { named.query(sql, params) { row, _ -> shiftEvent(row) } }
    }

    private fun shiftEvent(row: ResultSet) = ShiftEventRow(
        stored<ShiftEventKind>(row.getString("kind")),
        row.getObject("source_id", UUID::class.java),
        row.getObject("order_id", UUID::class.java),
        row.getString("label"),
        row.getObject("commercial_date", LocalDate::class.java),
        row.getObject("occurred_at", LocalDateTime::class.java),
        row.getBigDecimal("quantity"),
        row.getString("unit"),
        row.getObject("record_id", UUID::class.java),
    )

    override fun postings(plant: PlantId, metric: ManagementMetric, from: LocalDate, until: LocalDate): List<ManagementEntry> {
        val sql = LIMITED +
            """select * from management_posting where plant_id=? and metric=? and event_date between ? and ?
            order by event_date desc,source_id,kind,id"""
        return gate.run { db.query(sql, { row, _ -> posting(row) }, plant.value, metric.key, from, until) }
    }

    private fun posting(row: ResultSet) = ManagementEntry(
        row.getObject("id", UUID::class.java),
        row.getObject("source_id", UUID::class.java),
        row.getObject("dispatch_id", UUID::class.java),
        row.getString("kind"),
        row.getObject("event_date", LocalDate::class.java),
        row.getString("label"),
        row.getInt("quantity"),
        Money.of(row.getBigDecimal("unit_price")),
        Money.of(row.getBigDecimal("amount")),
    )
}
