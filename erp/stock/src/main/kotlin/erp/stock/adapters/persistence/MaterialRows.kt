package erp.stock.adapters.persistence

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.plain
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalUse
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.ReservationRelease
import erp.stock.application.InternalLots
import erp.stock.application.LedgerTotals
import erp.stock.application.MaterialAccounts
import erp.stock.application.MaterialWindows
import erp.stock.application.NewMovement
import erp.stock.application.Reservations
import erp.stock.domain.InternalLot
import erp.stock.domain.StockAccount
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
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
