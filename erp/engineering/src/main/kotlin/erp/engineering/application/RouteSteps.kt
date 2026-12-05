package erp.engineering.application

import erp.access.api.PlantSectors
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service

/** Setores da fábrica que são etapa da produção: a Engenharia os oferece no roteiro, ao lado das etapas padrão. */
@Service
class RouteSteps(private val sectors: PlantSectors) {
    fun sectorSteps(plant: PlantId): List<String> = sectors.sectors(plant).filter { it.productionStep }.map { it.name }.sorted()
}
