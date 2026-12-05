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
import erp.production.application.StepTotal
import erp.production.application.StoredRecount
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.StageCommand
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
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

internal const val CHUNK = 500

internal fun ResultSet.instant(column: String) = getObject(column, LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC)

/** Coluna de data e hora obrigatória. */
internal fun ResultSet.moment(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(ZoneOffset.UTC)
