package erp.stock.application

import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.util.UUID

/* Fatos do Estoque que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** Um lançamento alterou o saldo ou a reserva de uma peça na etapa [stage] (nula é a pronta); depois do commit, a peça é oferecida. */
data class PartMoved(override val plant: PlantId, val group: GroupId, val partId: UUID, val stage: String? = null) : PlantEvent

/** A reserva automática deu à OS [orderId] peças [partId] do estoque. */
data class StockPartsAllocated(override val plant: PlantId, val orderId: UUID, val partId: UUID) : PlantEvent

/** Uma abertura, entrada, estorno ou ajuste foi lançado no razão de um material. */
data class MaterialPosted(override val plant: PlantId, val materialId: UUID) : PlantEvent

/** O administrador ajustou o estoque de um produto acabado (ADR 0055). */
data class FinishedAdjusted(override val plant: PlantId, val productId: UUID) : PlantEvent

/** A baixa de um apontamento da OS [orderId] passou do saldo livre do material em [quantity]: o estoque ficou negativo. */
data class StockWentNegative(override val plant: PlantId, val materialId: UUID, val orderId: UUID, val quantity: Quantity) : PlantEvent
