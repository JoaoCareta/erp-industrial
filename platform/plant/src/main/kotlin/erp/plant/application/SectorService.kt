package erp.plant.application

import erp.plant.api.PlantSector
import erp.plant.api.PlantSectors
import erp.plant.api.SavedSector
import erp.plant.api.Sector
import erp.plant.api.SectorChange
import erp.plant.api.SectorInput
import erp.plant.api.SectorNames
import erp.plant.api.SectorRegistry
import erp.plant.domain.changed
import erp.plant.domain.code
import erp.plant.domain.isNewAmong
import erp.plant.domain.trimmedName
import erp.plant.domain.validate
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** O cadastro dos setores, sempre dentro da transação de quem administra a unidade ([SectorRegistry]). */
@Service
class SectorService(private val sectors: PlantSectors, private val names: SectorNames, private val repository: SectorRepository) :
    SectorRegistry {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun create(plant: PlantId, input: SectorInput): SavedSector {
        input.validate()
        val new = input.isNewAmong(names.names(plant), repository.sectorKey(plant, input.code))
        if (new) repository.createSector(plant, Sector(input.code, input.trimmedName, input.productionStep), input.id)
        return SavedSector(sector(plant, input.code), new)
    }

    /** Troca a marca e os parâmetros do setor; a troca que nada muda devolve o setor sem gravar. */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun update(plant: PlantId, id: String, change: SectorChange): SavedSector {
        val sector = sector(plant, id)
        val changed = sector.changed(change) ?: return SavedSector(sector, false)
        repository.updateSector(plant, changed)
        return SavedSector(changed, true)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun remove(plant: PlantId, id: String) = repository.removeSector(plant, id)

    private fun sector(plant: PlantId, id: String): PlantSector =
        sectors.sectors(plant).find { it.id == id } ?: notFound("Setor não encontrado")
}
