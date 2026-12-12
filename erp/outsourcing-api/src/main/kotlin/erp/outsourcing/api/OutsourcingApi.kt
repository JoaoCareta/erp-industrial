package erp.outsourcing.api

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import java.util.UUID

/* Linguagem publicada da Terceirização, lida pelo Painel. */

data class PendingLot(
    val shipmentId: UUID,
    val lotNumber: Long,
    val orderId: UUID,
    val orderNumber: Long,
    val quantity: Int,
    val pending: Int,
)

/** Lotes ainda com um mesmo terceiro, agrupados pela unidade do contrato. */
data class ServiceGroup(val partner: String, val unit: Shown, val lots: List<PendingLot>) {
    val openLots get() = lots.size
    val pending get() = lots.sumOf { it.pending.toLong() }
}

fun interface PendingServices {
    fun groups(plant: PlantId): List<ServiceGroup>
}

/** O terceiro devolveu ou perdeu peças de uma remessa. */
data class LotReturned(override val plant: PlantId, val shipmentId: UUID, val returned: Int, val lost: Int) : PlantEvent

/** Peças ou kits de uma OS seguiram para um terceiro. */
data class LotDispatched(override val plant: PlantId, val shipmentId: UUID, val orderId: UUID, val quantity: Int) : PlantEvent

/** Um complemento repôs perdas de um lote com o terceiro. */
data class LotSupplemented(override val plant: PlantId, val shipmentId: UUID, val quantity: Int) : PlantEvent

/** O lote foi encerrado com a perda: liberado pelas [returned] peças devolvidas, sem repor o que se perdeu. */
data class LotClosed(override val plant: PlantId, val shipmentId: UUID, val returned: Int) : PlantEvent
