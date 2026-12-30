package erp.production.adapters.persistence

import erp.production.application.StockPartOrders
import erp.production.domain.LostPart
import erp.production.domain.ProductionOrder
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.stock.api.production.StockPart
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
                'movementId',?,'pieceIndex',?,'stepIndex',?,'quantity',?,'unitCost',?,'at',$NOW))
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

    /** A quantidade recebida é zero: a versão anterior da API, que não conhece `lost`, lê a linha sem mudar a OS. */
    override fun lose(plant: PlantId, parts: Map<UUID, List<LostPart>>) {
        db.batchUpdate(
            """update production_order set stock_parts=json_array_append(coalesce(stock_parts,'[]'),'$',json_object(
                'movementId',?,'pieceIndex',?,'stepIndex',0,'quantity',0,'unitCost',null,'lost',?,'at',$NOW))
                where plant_id=? and id=?
                and not json_contains(coalesce(stock_parts,'[]'),json_object('movementId',?,'pieceIndex',?))""",
            parts.flatMap { (owner, lost) -> lost.map { owner to it } }.map { (owner, it) ->
                arrayOf<Any?>(
                    it.movementId.toString(),
                    it.pieceIndex,
                    it.quantity,
                    plant.value,
                    owner,
                    it.movementId.toString(),
                    it.pieceIndex,
                )
            },
        )
    }

    private companion object {
        /** A hora do banco em ISO 8601, a mesma que data as separações. */
        const val NOW = "date_format(utc_timestamp(6),'%Y-%m-%dT%H:%i:%s.%fZ')"
    }
}
