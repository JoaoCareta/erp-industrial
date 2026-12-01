package erp.dashboard

import erp.access.Access
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

data class ManagementEntry(val id: UUID, val sourceId: UUID, val dispatchId: UUID?, val kind: String, val date: LocalDate,
                           val label: String, val quantity: Int, val unitPrice: String, val amount: String)
data class ManagementPeriod(val total: String, val entries: List<ManagementEntry>)

@RestController
@RequestMapping("/api/units/{plant}/dashboard/management")
class Management(private val access: Access, private val db: JdbcTemplate) {
    /** As datas são as datas de negócio da unidade. O total e seu extrato compartilham a decisão de acesso e as mesmas linhas. */
    @erp.ScopedProjection
    @GetMapping("/{metric}")
    fun period(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable metric: String,
               @RequestParam from: LocalDate, @RequestParam until: LocalDate): ManagementPeriod {
        access.check(jwt,"dashboard.read",plant)
        access.check(jwt,"dashboard.management",plant)
        require(metric in setOf("sales","outsourcing") && from <= until)
        access.check(jwt,"$metric.read",plant)
        if (access.managed(jwt,plant)) access.check(jwt,if (metric=="sales") "dashboard.data.prices" else "dashboard.data.costs",plant)
        val rows = db.query("""select * from management_posting where plant_id=? and metric=? and event_date between ? and ?
            order by event_date desc,source_id,kind,id""", { row, _ ->
            ManagementEntry(row.getObject("id",UUID::class.java),row.getObject("source_id",UUID::class.java),
                row.getObject("dispatch_id",UUID::class.java),row.getString("kind"),row.getObject("event_date",LocalDate::class.java),row.getString("label"),
                row.getInt("quantity"),row.getBigDecimal("unit_price").toPlainString(),row.getBigDecimal("amount").toPlainString())
        },plant,metric,from,until)
        return ManagementPeriod(rows.sumOf { it.amount.toBigDecimal() }.setScale(2).toPlainString(),rows)
    }
}
