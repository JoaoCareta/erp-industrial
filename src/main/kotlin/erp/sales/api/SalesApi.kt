package erp.sales.api

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/** A venda foi confirmada e reservou os kits. */
data class SaleConfirmed(override val plant: PlantId, val saleId: UUID, val productId: UUID, val quantity: Int) : PlantEvent

/** Kits de uma venda foram expedidos. */
data class SaleDispatched(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent
