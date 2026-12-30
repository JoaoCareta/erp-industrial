package erp.purchasing.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos de Compras que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** Uma compra entrou no estoque. */
data class PurchaseRecorded(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** Uma compra foi estornada, e a entrada dela saiu do estoque. */
data class PurchaseReversed(override val plant: PlantId, val purchaseId: UUID) : PlantEvent

/** O preço por unidade digitado de uma matéria-prima mudou. */
data class MaterialPriceChanged(override val plant: PlantId, val materialId: UUID) : PlantEvent
