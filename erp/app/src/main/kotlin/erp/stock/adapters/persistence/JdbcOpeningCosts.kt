package erp.stock.adapters.persistence

import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import erp.stock.application.OpeningCostRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.util.UUID

@Repository
class JdbcOpeningCosts(private val db: JdbcTemplate) : OpeningCostRepository {
    override fun stored(plant: PlantId, materials: Collection<UUID>): Map<UUID, BigDecimal> = materials.chunked(IN_CHUNK).flatMap { ids ->
        db.query(
            """select material_id,opening_cost from stock_account
            where plant_id=? and opening_cost is not null and material_id in (${ids.joinToString(",") { "?" }})""",
            { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("opening_cost") },
            plant.value,
            *ids.toTypedArray(),
        )
    }.toMap()

    override fun store(plant: PlantId, material: UUID, cost: BigDecimal) {
        db.update("update stock_account set opening_cost=? where plant_id=? and material_id=?", cost, plant.value, material)
    }
}
