package erp.outsourcing.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos de Terceiros que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** O terceiro devolveu ou perdeu peças de uma remessa. */
data class LotReturned(override val plant: PlantId, val shipmentId: UUID, val returned: Int, val lost: Int) : PlantEvent

/** Peças ou kits de uma OS seguiram para um terceiro. */
data class LotDispatched(override val plant: PlantId, val shipmentId: UUID, val orderId: UUID, val quantity: Int) : PlantEvent

/** Um complemento repôs perdas de um lote com o terceiro. */
data class LotSupplemented(override val plant: PlantId, val shipmentId: UUID, val quantity: Int) : PlantEvent

/** O lote foi encerrado com a perda: liberado pelas [returned] peças devolvidas, sem repor o que se perdeu. */
data class LotClosed(override val plant: PlantId, val shipmentId: UUID, val returned: Int) : PlantEvent
