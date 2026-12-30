package erp.plant.adapters.persistence

import erp.plant.api.PlantSector
import erp.plant.api.PlantSectors
import erp.plant.api.Sector
import erp.plant.api.SectorNames
import erp.plant.application.SectorRepository
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.util.UUID

private val parameters = object : TypeReference<List<SectorParameter>>() {}

@Repository
class JdbcPlantSectors(private val db: JdbcTemplate, private val json: ObjectMapper) :
    PlantSectors,
    SectorNames,
    SectorRepository {
    override fun sectors(plant: PlantId): List<PlantSector> = db.query(
        "select id,name,production_step,parameters,revision from sector where plant_id=? order by name,id",
        { row, _ ->
            PlantSector(
                row.getString("id"),
                row.getString("name"),
                row.getBoolean("production_step"),
                json.readValue(row.getString("parameters"), parameters),
                row.getInt("revision"),
            )
        },
        plant.value,
    )

    override fun names(plant: PlantId): List<Sector> = db.query(
        "select id,name,production_step from sector where plant_id=? order by name,id",
        { row, _ -> Sector(row.getString(1), row.getString(2), row.getBoolean(3)) },
        plant.value,
    )

    /** As fábricas são as de um grupo, poucas: o `in` não precisa de lotes. Sem fábrica não há o que consultar. */
    override fun names(plants: Collection<PlantId>): Map<PlantId, List<Sector>> {
        if (plants.isEmpty()) return emptyMap()
        return db.query(
            "select plant_id,id,name,production_step from sector where plant_id in (${plants.joinToString(",") { "?" }}) order by name,id",
            { row, _ -> PlantId(row.getString(1)) to Sector(row.getString(2), row.getString(3), row.getBoolean(4)) },
            *plants.map { it.value }.toTypedArray(),
        ).groupBy({ it.first }, { it.second })
    }

    override fun createSector(plant: PlantId, sector: Sector, key: UUID?) {
        db.update(
            "insert into sector(plant_id,id,name,production_step,request_key) values(?,?,?,?,?)",
            plant.value,
            sector.id,
            sector.name,
            sector.productionStep,
            key,
        )
    }

    override fun sectorKey(plant: PlantId, id: String): UUID? = db.queryForList(
        "select request_key from sector where plant_id=? and id=?",
        UUID::class.java,
        plant.value,
        id,
    ).singleOrNull()

    override fun updateSector(plant: PlantId, sector: PlantSector) {
        db.update(
            "update sector set production_step=?,parameters=?,revision=? where plant_id=? and id=?",
            sector.productionStep,
            json.writeValueAsString(sector.parameters),
            sector.revision,
            plant.value,
            sector.id,
        )
    }

    override fun removeSector(plant: PlantId, id: String) {
        db.update("delete from sector where plant_id=? and id=?", plant.value, id)
    }
}
