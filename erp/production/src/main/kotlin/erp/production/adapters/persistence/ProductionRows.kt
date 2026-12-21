package erp.production.adapters.persistence

import erp.production.api.Consumption
import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageReport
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
import erp.shared.kernel.RouteStep
import erp.shared.kernel.UnitCost
import erp.shared.kernel.plain
import erp.stock.api.StockPart
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** O inteiro anulável de [column] em minutos; nulo quando a coluna é nula. */
internal fun ResultSet.minutes(column: String): Long? = getObject(column, Int::class.javaObjectType)?.toLong()

internal fun ResultSet.instant(column: String) = getObject(column, LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC)

/** Um material de apontamento ou de encerramento: previsto, real e o custo gravado. */
internal fun ResultSet.reportMaterial() = ReportMaterial(
    getObject("material_id", UUID::class.java),
    Quantity.of(getBigDecimal("planned")),
    Quantity.of(getBigDecimal("actual")),
    getBigDecimal("unit_cost")?.let(UnitCost::of),
)

/** A peça do estoque como a coluna `stock_parts` a guarda: o custo da reserva em reais, sem o tipo do kernel. */
private data class StoredStockPart(
    val movementId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val unitCost: BigDecimal?,
)

private fun ObjectMapper.stockParts(text: String?): List<StockPart> = text?.let { readValue<List<StoredStockPart>>(it) }.orEmpty()
    .map { StockPart(it.movementId, it.pieceIndex, it.stepIndex, it.quantity, it.unitCost?.let(UnitCost::of)) }

/** A lista de uma coluna JSON que pode ser nula; nula, vazia. */
private inline fun <reified T> ObjectMapper.list(text: String?): List<T> = text?.let { readValue<List<T>>(it) }.orEmpty()

private fun ObjectMapper.output(text: String?): OrderOutput? = text?.let { readValue<OrderOutput>(it) }

/** A linha de `production_order`, com as colunas JSON lidas por [json]. */
internal fun orderRows(json: ObjectMapper) = RowMapper { row, _ ->
    ProductionOrder(
        row.getObject("id", UUID::class.java), row.getLong("plant_number"), row.getObject("product_id", UUID::class.java),
        row.getString("product_code"), row.getString("product_name"), row.getInt("version"), row.getInt("quantity"),
        row.moment("created_at"), row.instant("released_at"),
        json.readValue<List<OrderPiece>>(row.getString("pieces")), json.readValue<List<OrderMaterial>>(row.getString("materials")),
        row.instant("closed_at"), row.getString("closure_reason"),
        json.output(row.getString("stock_output")),
        json.list<MaterialShortage>(row.getString("shortage")),
        json.list<RouteStep>(row.getString("product_steps")),
        json.stockParts(row.getString("stock_parts")),
        bundleLines = json.list<OrderBundleLine>(row.getString("bundle_lines")),
    )
}

/** Coluna de data e hora obrigatória. */
internal fun ResultSet.moment(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(ZoneOffset.UTC)
