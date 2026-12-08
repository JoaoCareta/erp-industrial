package erp.stock.application

import erp.shared.kernel.PlantId
import java.util.UUID

/**
 * Exemplo ruim do `HarnessSelfTest`: uma leitura por porta para cada elemento, direto num `map`, por um método num `for`
 * e com o nome de uma leitura que começa como um verbo de gravação (`reserved`).
 */
class LoopFixture(private val accounts: MaterialAccounts) {
    fun direct(plant: PlantId, materials: List<UUID>) = materials.map { accounts.find(plant, it) }

    fun indirect(plant: PlantId, materials: List<UUID>) {
        for (material in materials) load(plant, material)
    }

    fun locks(plant: PlantId, materials: List<UUID>) = materials.forEach { accounts.lock(plant, it) }

    fun participle(plant: PlantId, materials: List<UUID>) = materials.map { accounts.reserved(plant, it) }

    private fun load(plant: PlantId, material: UUID) = accounts.physical(plant, material)
}
