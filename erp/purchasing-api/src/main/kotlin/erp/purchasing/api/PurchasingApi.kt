package erp.purchasing.api

import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import java.util.UUID

enum class PriceMethod(override val key: String) : Keyed {
    LAST("last"),
    AVERAGE("average"),
    ;

    override fun toString() = key
}

/** Preço das compras efetivas da fábrica, usado pela simulação de custos. */
fun interface PurchasePrices {
    /** Custo unitário dos [materials] que têm compra; os sem compra ficam fora do mapa. */
    fun unitCosts(plant: PlantId, method: PriceMethod, materials: Set<UUID>): Map<UUID, UnitCost>
}

/** Uma compra entrou no estoque. */
data class PurchaseRecorded(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** Uma compra foi estornada, e a entrada dela saiu do estoque. */
data class PurchaseReversed(override val plant: PlantId, val purchaseId: UUID) : PlantEvent
