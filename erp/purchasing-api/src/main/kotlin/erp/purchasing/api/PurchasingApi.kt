package erp.purchasing.api

import erp.shared.kernel.GroupId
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

/** O custo por unidade de um material, na unidade [unitId] em que ele foi comprado ou digitado. */
data class UnitPrice(val cost: UnitCost, val unitId: UUID) {
    /** O custo na unidade [unit] da ficha. Não há conversão entre unidades: em outra, o preço não vale e vem nulo. */
    fun inUnit(unit: UUID?): UnitCost? = cost.takeIf { unitId == unit }
}

/** Preço em uso da fábrica, usado pela simulação de custos: o digitado em Compras ou o das compras efetivas. */
fun interface PurchasePrices {
    /**
     * Custo unitário dos [materials]: o preço digitado quando é mais recente que a última compra; senão o das compras, pelo
     * [method], com a unidade em que ele está. Os sem compra nem preço digitado ficam fora do mapa.
     */
    fun unitCosts(group: GroupId, plant: PlantId, method: PriceMethod, materials: Set<UUID>): Map<UUID, UnitPrice>
}

/** Uma compra entrou no estoque. */
data class PurchaseRecorded(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** Uma compra foi estornada, e a entrada dela saiu do estoque. */
data class PurchaseReversed(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** O preço por unidade digitado de uma matéria-prima mudou. */
data class MaterialPriceChanged(override val plant: PlantId, val materialId: UUID) : PlantEvent
