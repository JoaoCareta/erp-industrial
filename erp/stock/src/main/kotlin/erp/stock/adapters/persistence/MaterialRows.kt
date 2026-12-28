package erp.stock.adapters.persistence

import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

internal fun LocalDateTime.utc(): Instant = toInstant(ZoneOffset.UTC)

internal fun List<UUID>.marks() = joinToString(",") { "?" }

/** O saldo livre (físico menos reservado) dos materiais de [chunk] que têm movimento ou reserva na fábrica. */
internal fun JdbcTemplate.freeBalances(plant: PlantId, chunk: List<UUID>): Map<UUID, BigDecimal> = query(
    """select material_id,sum(quantity) from (
        select material_id,quantity from stock_movement where plant_id=? and material_id in (${chunk.marks()})
        union all
        select material_id,-(quantity - consumed - relinquished) from stock_reservation where plant_id=? and material_id in (${chunk.marks()})
    ) balance group by material_id""",
    { row, _ -> row.getObject(1, UUID::class.java) to row.getBigDecimal(2) },
    plant.value,
    *chunk.toTypedArray(),
    plant.value,
    *chunk.toTypedArray(),
).toMap()
