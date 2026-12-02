package erp.production.application

import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.api.StageReportEntry
import erp.production.domain.KitRecount
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.StageCommand
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import java.time.LocalDateTime
import java.util.UUID

data class NewOrder(
    val plant: String,
    val id: UUID,
    val productId: UUID,
    val version: Int,
    val quantity: Int,
    val productCode: String,
    val productName: String,
    val materials: List<OrderMaterial>,
    val pieces: List<OrderPiece>,
    val output: OrderOutput?,
    val actor: Actor,
)

/** Progresso de uma linha do roteiro: OS, peça, etapa e quantidade apontada. */
data class StepTotal(val order: UUID, val piece: Int, val step: Int, val amount: Long)

interface OrderRepository {
    fun list(plant: String): List<ProductionOrder>

    fun released(plant: String): List<ProductionOrder>

    /** OS de montagem já liberadas, abertas ou encerradas. */
    fun assemblyOrders(plant: String): List<ProductionOrder>

    fun find(plant: String, id: UUID, lock: Boolean): ProductionOrder?

    /** Insere a OS ou mantém a existente com a mesma chave. */
    fun insertIfAbsent(order: NewOrder)

    fun markReleased(plant: String, id: UUID, actor: Actor)

    fun markClosed(plant: String, id: UUID, actor: Actor, reason: String)
}

interface StageReports {
    fun forOrder(plant: String, order: UUID): List<StageReport>

    fun forOpenOrders(plant: String): Map<UUID, List<StageReport>>

    /** Apontamentos mais recentes da fábrica, já com o número da OS, a peça e a etapa. */
    fun recent(plant: PlantId, limit: Int): List<StageReportEntry>

    fun assemblyProgress(plant: String): List<StepTotal>

    /** Nome da etapa de cada apontamento, pela OS e pela chave do apontamento. */
    fun stageNames(plant: String, reports: Collection<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, String>

    fun insert(plant: String, order: UUID, request: UUID, command: StageCommand, actor: Actor, actorName: String, at: LocalDateTime)
}

interface KitReceiptRepository {
    fun received(plant: String, order: UUID): Int

    fun quantityOf(plant: String, order: UUID, request: UUID): Int?

    fun insert(plant: String, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String)

    fun lines(plant: String, order: UUID): List<ReceiptRevision>

    fun revise(plant: String, order: UUID, receipt: UUID, effective: Int)
}

data class StoredRecount(val id: UUID, val orderId: UUID, val recount: KitRecount, val actor: String, val createdAt: String)

interface RecountRepository {
    fun all(plant: String): List<StoredRecount>

    fun find(plant: String, order: UUID, id: UUID): StoredRecount?

    fun insert(plant: String, order: UUID, id: UUID, recount: KitRecount, actor: Actor)

    fun resolve(plant: String, order: UUID, id: UUID, reason: String, actor: Actor)
}
