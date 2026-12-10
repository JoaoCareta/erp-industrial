package erp.access.adapters.persistence

import erp.access.api.PlantSector
import erp.access.api.PlantSectors
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper

private val parameters = object : TypeReference<List<SectorParameter>>() {}

@Repository
class JdbcPlantSectors(private val db: JdbcTemplate, private val json: ObjectMapper) : PlantSectors {
    override fun sectors(plant: PlantId): List<PlantSector> = db.query(
        "select id,name,production_step,cutting,parameters from sector where plant_id=? order by name,id",
        { row, _ ->
            PlantSector(
                row.getString("id"),
                row.getString("name"),
                row.getBoolean("production_step"),
                row.getBoolean("cutting"),
                json.readValue(row.getString("parameters"), parameters),
            )
        },
        plant.value,
    )
}
