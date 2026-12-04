package erp.costs.adapters.persistence

import erp.costs.application.StageRateRepository
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.util.UUID

@Repository
class JdbcStageRates(private val db: JdbcTemplate) : StageRateRepository {
    override fun stored(plant: PlantId): Map<String, BigDecimal> = db.query(
        "select stage,rate from cost_stage_rate where plant_id=? order by stage",
        { row, _ -> row.getString("stage") to row.getBigDecimal("rate") },
        plant.value,
    ).toMap()

    override fun store(plant: PlantId, rates: Map<String, BigDecimal>) {
        db.batchUpdate(
            "insert into cost_stage_rate(plant_id,stage,rate) values(?,?,?) on duplicate key update rate=values(rate)",
            rates.map { (stage, rate) -> arrayOf<Any>(plant.value, stage, rate) },
        )
    }

    override fun materialPrices(plant: PlantId): Map<UUID, BigDecimal> = db.query(
        "select material_id,price from cost_material_price where plant_id=?",
        { row, _ -> row.getObject("material_id", UUID::class.java) to row.getBigDecimal("price") },
        plant.value,
    ).toMap()

    override fun storeMaterialPrices(plant: PlantId, prices: Map<UUID, BigDecimal>) {
        db.batchUpdate(
            "insert into cost_material_price(plant_id,material_id,price) values(?,?,?) on duplicate key update price=values(price)",
            prices.map { (material, price) -> arrayOf<Any>(plant.value, material, price) },
        )
    }
}
