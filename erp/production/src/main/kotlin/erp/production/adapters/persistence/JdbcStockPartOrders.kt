package erp.production.adapters.persistence

import erp.production.application.StockPartOrders
import erp.shared.kernel.PlantId
import erp.stock.api.StockPart
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcStockPartOrders(private val db: JdbcTemplate) : StockPartOrders {
    override fun add(plant: PlantId, order: UUID, parts: List<StockPart>) {
        db.batchUpdate(
            """update production_order set stock_parts=json_array_append(coalesce(stock_parts,'[]'),'$',json_object(
                'movementId',?,'pieceIndex',?,'stepIndex',?,'quantity',?,'unitCost',?))
                where plant_id=? and id=? and not json_contains(coalesce(stock_parts,'[]'),json_object('movementId',?))""",
            parts.map {
                arrayOf<Any?>(
                    it.movementId.toString(),
                    it.pieceIndex,
                    it.stepIndex,
                    it.quantity,
                    it.unitCost?.amount,
                    plant.value,
                    order,
                    it.movementId.toString(),
                )
            },
        )
    }
}
