package erp.purchasing.api

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.math.BigDecimal
import java.util.UUID

@Suppress("EnumEntryName")
enum class PriceMethod { last, average }

/** Preço das compras efetivas da fábrica, usado pela simulação de custos. */
fun interface PurchasePrices {
    fun unitCosts(plant: PlantId, method: PriceMethod): Map<UUID, BigDecimal>
}

/** Uma compra entrou no estoque. */
data class PurchaseRecorded(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** Uma compra foi estornada, e a entrada dela saiu do estoque. */
data class PurchaseReversed(override val plant: PlantId, val purchaseId: UUID) : PlantEvent
