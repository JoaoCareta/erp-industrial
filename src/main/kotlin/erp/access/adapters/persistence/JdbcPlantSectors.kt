package erp.access.adapters.persistence

import erp.access.api.PlantSector
import erp.access.api.PlantSectors
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class JdbcPlantSectors(private val db: JdbcTemplate) : PlantSectors {
    override fun sectors(plant: PlantId): List<PlantSector> = db.query(
        "select id,name from sector where plant_id=?",
        { row, _ -> PlantSector(row.getString("id"), row.getString("name")) },
        plant.value,
    )
}
