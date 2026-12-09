package erp.production.adapters.persistence

import erp.production.application.StockPartOrders
import erp.production.domain.ProductionOrder
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.stock.api.StockPart
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Repository
class JdbcStockPartOrders(private val db: JdbcTemplate, json: ObjectMapper) : StockPartOrders {
    private val order = orderRows(json)

    /** As OS saem travadas na ordem da chave em cada lote, a mesma para quem trava o mesmo conjunto; depois, pela liberação. */
    override fun lockReleased(plant: PlantId, ids: Collection<UUID>): List<ProductionOrder> =
        ids.distinct().sorted().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select * from production_order where plant_id=? and released_at is not null and closed_at is null
                and id in (${chunk.joinToString(",") { "?" }}) order by id for update""",
                order,
                plant.value,
                *chunk.toTypedArray(),
            )
        }.sortedWith(compareBy({ it.releasedAt }, { it.number }))

    override fun add(plant: PlantId, parts: Map<UUID, List<StockPart>>) {
        db.batchUpdate(
            """update production_order set stock_parts=json_array_append(coalesce(stock_parts,'[]'),'$',json_object(
                'movementId',?,'pieceIndex',?,'stepIndex',?,'quantity',?,'unitCost',?))
                where plant_id=? and id=? and not json_contains(coalesce(stock_parts,'[]'),json_object('movementId',?))""",
            parts.flatMap { (owner, received) -> received.map { owner to it } }.map { (owner, it) ->
                arrayOf<Any?>(
                    it.movementId.toString(),
                    it.pieceIndex,
                    it.stepIndex,
                    it.quantity,
                    it.unitCost?.amount,
                    plant.value,
                    owner,
                    it.movementId.toString(),
                )
            },
        )
    }
}
