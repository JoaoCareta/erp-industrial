package erp.sales.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos de Vendas que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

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

/**
 * O estorno comercial de [quantity] unidades de uma remessa foi reconhecido: muda o valor da venda, não o estoque. O produto que
 * volta é outro fato, o [SaleReturned].
 */
data class SaleAdjusted(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent
