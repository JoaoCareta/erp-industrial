package erp.costs.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos de Custos que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** As taxas ou a situação de um canal de venda mudaram. */
data class ChannelChanged(override val plant: PlantId, val channelId: String) : PlantEvent

/** O anúncio de um produto num canal mudou. */
data class ListingChanged(override val plant: PlantId, val productId: UUID, val channelId: String) : PlantEvent

/** O preço base de venda de um produto mudou (gravado ou apagado). */
data class BasePriceChanged(override val plant: PlantId, val productId: UUID) : PlantEvent

/** O R$/hora de etapas da fábrica mudou; [stages] traz só as etapas alteradas. */
data class StageRatesChanged(override val plant: PlantId, val stages: Set<String>) : PlantEvent

/** A OS de intermediário recebeu a estimativa de custo unitário. */
data class InternalCostEstimated(override val plant: PlantId, val orderId: UUID) : PlantEvent
