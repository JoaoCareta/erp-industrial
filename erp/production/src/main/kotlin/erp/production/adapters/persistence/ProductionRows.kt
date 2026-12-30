package erp.production.adapters.persistence

import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.domain.LostPart
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.UnitCost
import erp.stock.api.production.StockPart
import org.springframework.jdbc.core.RowMapper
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

/**
 * A peça do estoque como a coluna `stock_parts` a guarda: o custo da reserva em reais, sem o tipo do kernel, e a hora ([at], nula
 * nas antigas). A que tem [lost] quebrou enquanto a OS a guardava ([LostPart]) e não é peça recebida.
 */
private data class StoredStockPart(
    val movementId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val unitCost: BigDecimal?,
    val lost: Int? = null,
    val at: Instant? = null,
)

private fun List<StoredStockPart>.received(): List<StockPart> = filter { it.lost == null }
    .map { StockPart(it.movementId, it.pieceIndex, it.stepIndex, it.quantity, it.unitCost?.let(UnitCost::of), it.at) }

private fun List<StoredStockPart>.lost(): List<LostPart> =
    mapNotNull { part -> part.lost?.let { LostPart(part.movementId, part.pieceIndex, it, part.at) } }

/** A lista de uma coluna JSON que pode ser nula; nula, vazia. */
private inline fun <reified T> ObjectMapper.list(text: String?): List<T> = text?.let { readValue<List<T>>(it) }.orEmpty()

private fun ObjectMapper.output(text: String?): OrderOutput? = text?.let { readValue<OrderOutput>(it) }

/** A linha de `production_order`, com as colunas JSON lidas por [json]. */
internal fun orderRows(json: ObjectMapper) = RowMapper { row, _ ->
    val stored = json.list<StoredStockPart>(row.getString("stock_parts"))
    ProductionOrder(
        row.getObject("id", UUID::class.java), row.getLong("plant_number"), row.getObject("product_id", UUID::class.java),
        row.getString("product_code"), row.getString("product_name"), row.getInt("version"), row.getInt("quantity"),
        row.moment("created_at"), row.instant("released_at"),
        json.readValue<List<OrderPiece>>(row.getString("pieces")), json.readValue<List<OrderMaterial>>(row.getString("materials")),
        row.instant("closed_at"), row.getString("closure_reason"),
        json.output(row.getString("stock_output")),
        json.list<MaterialShortage>(row.getString("shortage")),
        json.list<RouteStep>(row.getString("product_steps")),
        stored.received(),
        bundleLines = json.list<OrderBundleLine>(row.getString("bundle_lines")),
        lostParts = stored.lost(),
        groupId = GroupId(row.getString("group_id")),
        partsSettledAt = row.instant("parts_settled_at"),
    )
}

/** Coluna de data e hora obrigatória. */
internal fun ResultSet.moment(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(ZoneOffset.UTC)
