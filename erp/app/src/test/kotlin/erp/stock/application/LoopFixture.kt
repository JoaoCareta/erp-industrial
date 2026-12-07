package erp.stock.application

import erp.shared.kernel.PlantId
import java.util.UUID

/** Exemplo ruim do `HarnessSelfTest`: uma leitura por porta para cada elemento, direto num `map` e por um método num `for`. */
class LoopFixture(private val accounts: MaterialAccounts) {
    fun direct(plant: PlantId, materials: List<UUID>) = materials.map { accounts.find(plant, it) }

    fun indirect(plant: PlantId, materials: List<UUID>) {
        for (material in materials) load(plant, material)
    }

    fun locks(plant: PlantId, materials: List<UUID>) = materials.forEach { accounts.lock(plant, it) }

    private fun load(plant: PlantId, material: UUID) = accounts.physical(plant, material)
}
