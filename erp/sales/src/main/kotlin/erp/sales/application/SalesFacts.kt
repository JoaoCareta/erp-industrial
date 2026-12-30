package erp.sales.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/**
 * O estorno comercial de [quantity] unidades de uma remessa foi reconhecido: muda o valor da venda, não o estoque. Só o Painel o
 * ouve, como qualquer `PlantEvent` (ADR 0025). O produto que volta é outro fato, o `SaleReturned`.
 */
data class SaleAdjusted(override val plant: PlantId, val saleId: UUID, val quantity: Int) : PlantEvent
