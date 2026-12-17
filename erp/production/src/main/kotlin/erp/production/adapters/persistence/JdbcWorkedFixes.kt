package erp.production.adapters.persistence

import erp.access.api.PlantAccess
import erp.production.application.WorkedFixes
import erp.shared.kernel.PlantId
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.UUID

@Repository
class JdbcWorkedFixes(private val db: JdbcTemplate) : WorkedFixes {
    override fun correction(plant: PlantId, order: UUID, request: UUID): Pair<UUID, Long>? = db.query(
        "select report_id, minutes from production_report_worked_fix where plant_id=? and order_id=? and request_id=?",
        { row, _ -> row.getObject("report_id", UUID::class.java) to row.getLong("minutes") },
        plant.value,
        order,
        request,
    ).singleOrNull()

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
