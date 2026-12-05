package erp.costs.adapters.persistence

import erp.costs.application.StageRateRepository
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal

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
}
