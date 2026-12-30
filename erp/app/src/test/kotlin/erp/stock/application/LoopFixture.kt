package erp.stock.application

import erp.production.application.OrderProgress
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.StockReservations
import java.util.UUID

/**
 * Exemplo ruim do `HarnessSelfTest`: uma leitura por porta para cada elemento, direto num `map`, por um método num `for`
 * e com o nome de uma leitura que começa como um verbo de gravação (`reserved`); pela porta do contrato de um consumidor só; por
 * outro serviço ou componente, sem interface no meio; e pela conferência (`require`) que lê o banco e não devolve nada.
 */
class LoopFixture(
    private val accounts: MaterialAccounts,
    private val reservations: StockReservations,
    private val units: AccountUnits,
    private val progress: OrderProgress,
    private val inventory: StockInventoryService,
) {
    fun direct(plant: PlantId, materials: List<UUID>) = materials.map { accounts.find(plant, it) }

    fun indirect(plant: PlantId, materials: List<UUID>) {
        for (material in materials) load(plant, material)
    }

    fun locks(plant: PlantId, materials: List<UUID>) = materials.forEach { accounts.lock(plant, it) }

    fun participle(plant: PlantId, materials: List<UUID>) = materials.map { accounts.reserved(plant, it) }

    fun published(plant: PlantId, orders: List<UUID>) = orders.map { reservations.left(plant, listOf(it)) }

    fun service(group: GroupId, plant: PlantId, materials: List<UUID>) = materials.map { units.units(group, plant, setOf(it)) }

    fun component(plant: PlantId, orders: List<UUID>) = orders.map { progress.order(plant, it) }

    fun checked(plant: PlantId, sources: List<UUID>) = sources.forEach { inventory.requireStockEntry(plant, it) }

    private fun load(plant: PlantId, material: UUID) = accounts.physical(plant, material)
}
