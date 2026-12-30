package erp.planning.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos do Planejamento que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** Peças foram separadas para montar kits de uma OS. */
data class KitsSeparated(override val plant: PlantId, val orderId: UUID, val kits: Int) : PlantEvent

/** Uma separação de uma OS foi cancelada e as peças voltaram ao saldo livre. */
data class SeparationCancelled(override val plant: PlantId, val orderId: UUID) : PlantEvent
