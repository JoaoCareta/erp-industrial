package erp.sales.api

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/** A venda foi confirmada e reservou os kits. */
data class SaleConfirmed(override val plant: PlantId, val saleId: UUID, val productId: UUID, val quantity: Int) : PlantEvent

/** Kits de uma venda foram expedidos. */
data class SaleDispatched(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent

/** O estoque inicial de kits prontos de um produto foi lançado. */
data class KitStockOpened(override val plant: PlantId, val productId: UUID, val kits: Int) : PlantEvent

/** O administrador corrigiu o estoque inicial de kits de um produto: de [before] para [after] kits. */
data class KitStockCorrected(override val plant: PlantId, val productId: UUID, val before: Long, val after: Long) : PlantEvent

/** Uma venda foi cancelada. */
data class SaleCancelled(override val plant: PlantId, val saleId: UUID) : PlantEvent

/** Kits de uma venda despachada voltaram e foram inspecionados: [quantity] soma os aproveitáveis e os avariados. */
data class SaleReturned(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent

/** Uma inspeção da devolução foi estornada: os [quantity] kits dela deixam de contar como inspecionados. */
data class SaleInspectionReversed(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent
