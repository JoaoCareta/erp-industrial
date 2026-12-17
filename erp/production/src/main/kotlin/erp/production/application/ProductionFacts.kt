package erp.production.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos da Produção que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa, e por isso moram aqui. */

/** Peças concluídas ou perdidas numa etapa do roteiro. Uma repetição do mesmo apontamento não publica outro fato. */
data class StageReported(
    override val plant: PlantId,
    val orderId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val lost: Int,
) : PlantEvent

/** Um apontamento foi estornado: as peças voltaram à etapa e o consumo ao estoque. A repetição não publica outro fato. */
data class StageReportReversed(override val plant: PlantId, val orderId: UUID, val reportId: UUID) : PlantEvent

/** O administrador corrigiu o tempo de um apontamento. A repetição da chave não publica outro fato. */
data class StageWorkedCorrected(override val plant: PlantId, val orderId: UUID, val reportId: UUID) : PlantEvent

/** A OS foi liberada e reservou os materiais. */
data class OrderReleased(override val plant: PlantId, val orderId: UUID) : PlantEvent

/**
 * A OS foi encerrada: a perda conferida de cada material saiu do estoque, a reserva restante (a sobra) voltou ao livre e as
 * separações abertas foram canceladas.
 */
data class OrderClosed(override val plant: PlantId, val orderId: UUID) : PlantEvent

/** Uma OS foi criada como rascunho a partir de uma ficha publicada. */
data class OrderCreated(override val plant: PlantId, val orderId: UUID) : PlantEvent

/** A conferência recebeu kits prontos, ou registrou perdas, de uma OS. */
data class KitsReceived(override val plant: PlantId, val orderId: UUID, val quantity: Int, val lost: Int) : PlantEvent

/** Uma conferência de kits foi recontada. */
data class ReceiptRecounted(override val plant: PlantId, val orderId: UUID, val receiptId: UUID, val counted: Int) : PlantEvent

/** Uma recontagem pendente foi resolvida. */
data class RecountResolved(override val plant: PlantId, val orderId: UUID) : PlantEvent

/** Uma pessoa iniciou a etapa no Kanban. A repetição da chave e o segundo início dela na etapa não publicam. */
data class StageStarted(override val plant: PlantId, val orderId: UUID, val pieceIndex: Int, val stepIndex: Int) : PlantEvent

/** Uma pessoa cancelou o próprio início [startId]. O cancelamento do que já não está aberto não publica. */
data class StageStartCancelled(override val plant: PlantId, val orderId: UUID, val startId: UUID) : PlantEvent
