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
import erp.production.domain.ReportMaterial
import erp.production.domain.StageCommand
import erp.production.domain.StepTotal
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.kernel.plain
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

internal fun ResultSet.instant(column: String) = getObject(column, LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC)

/** Um material de apontamento ou de encerramento: previsto, real e o custo gravado. */
internal fun ResultSet.reportMaterial() = ReportMaterial(
    getObject("material_id", UUID::class.java),
    Quantity.of(getBigDecimal("planned")),
    Quantity.of(getBigDecimal("actual")),
    getBigDecimal("unit_cost")?.let(UnitCost::of),
)

/** Coluna de data e hora obrigatória. */
internal fun ResultSet.moment(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(ZoneOffset.UTC)
