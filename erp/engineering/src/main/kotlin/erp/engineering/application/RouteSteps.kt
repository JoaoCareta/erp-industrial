package erp.engineering.application

import erp.engineering.domain.Routing
import erp.plant.api.PlantSectors
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import org.springframework.stereotype.Service

/**
 * Setor da fábrica que a Engenharia oferece como responsável por uma etapa do roteiro; [parameters] são os
 * campos que o cartão da etapa desse setor mostra.
 */
data class RouteSector(val id: String, val name: String, val parameters: List<SectorParameter> = emptyList())

/** Setores da fábrica que são etapa da produção: a Engenharia os oferece no roteiro, ao lado das etapas padrão. */
@Service
class RouteSteps(private val sectors: PlantSectors) {
    fun sectorSteps(plant: PlantId): List<RouteSector> = Routing.sectorSteps(sectors.sectors(plant))
        .map { RouteSector(it.id, it.name, it.parameters) }
}
