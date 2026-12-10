package erp.engineering.application

import erp.access.api.PlantSectors
import erp.engineering.api.RouteSector
import erp.engineering.domain.Routing
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service

/** Setores da fábrica que são etapa da produção: a Engenharia os oferece no roteiro, ao lado das etapas padrão. */
@Service
class RouteSteps(private val sectors: PlantSectors) {
    fun sectorSteps(plant: PlantId): List<RouteSector> = Routing.sectorSteps(sectors.sectors(plant))
        .map { RouteSector(it.id, it.name, it.cutting, it.parameters) }
}
