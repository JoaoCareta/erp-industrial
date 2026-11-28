package erp.dashboard

import erp.access.Access
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.*
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

data class ShiftEvent(val kind:String,val sourceId:UUID,val orderId:UUID?,val label:String,val date:String,val quantity:String,val unit:String,val recordId:UUID)

@RestController
@RequestMapping("/api/units/{plant}/dashboard")
class Dashboard(private val access:Access,private val db:JdbcTemplate) {
    /** As datas operacionais seguem o calendário da fábrica. Clientes anteriores ainda podem informar um deslocamento explícito. */
    @GetMapping fun events(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@RequestParam from:LocalDate,
            @RequestParam until:LocalDate,@RequestParam(required=false) offset:Int?):List<ShiftEvent> {
        access.check(jwt,"dashboard.read",plant)
        require(from<=until && (offset == null || offset in -1080..1080))
        val zone=offset?.let { ZoneOffset.ofTotalSeconds(it*60) } ?: java.time.ZoneId.of(
            db.queryForList("select time_zone from plant_calendar where plant_id=?",String::class.java,plant).singleOrNull() ?: "America/Sao_Paulo")
        val start=from.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
        val end=until.plusDays(1).atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
        return db.query("""select e.*,coalesce(p.id,e.order_id,e.source_id) as record_id from shift_event e
            left join stock_movement m on e.kind='purchase' and e.commercial_date is null
                and m.plant_id=e.plant_id and m.request_id=e.source_id and m.kind='reversal'
            left join material_purchase p on p.plant_id=m.plant_id and p.movement_id=m.source_id
            where e.plant_id=? and exists(select 1 from effective_action a where
            a.issuer=? and a.subject=? and a.plant_id=e.plant_id and a.sector_id is null and a.action=e.grant_name)
            and ((e.commercial_date is not null and e.commercial_date between ? and ?) or
            (e.commercial_date is null and e.occurred_at>=? and e.occurred_at<?)) order by e.occurred_at desc,e.source_id""",
            {r,_-> ShiftEvent(r.getString("kind"),r.getObject("source_id",UUID::class.java),r.getObject("order_id",UUID::class.java),
                r.getString("label"),r.getString("commercial_date") ?: r.getObject("occurred_at",java.time.LocalDateTime::class.java).atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime().toString(),
                r.getBigDecimal("quantity").stripTrailingZeros().toPlainString(),r.getString("unit"),r.getObject("record_id",UUID::class.java))},
            plant,jwt.issuer.toString(),jwt.subject,from,until,start,end)
    }
}
