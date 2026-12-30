package erp.stock.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/** Um lançamento alterou o saldo ou a reserva de uma peça na etapa [stage] (nula é a pronta); depois do commit, a peça é oferecida. */
data class PartMoved(override val plant: PlantId, val group: GroupId, val partId: UUID, val stage: String? = null) : PlantEvent

/** A reserva automática deu à OS [orderId] peças [partId] do estoque. */
data class StockPartsAllocated(override val plant: PlantId, val orderId: UUID, val partId: UUID) : PlantEvent
