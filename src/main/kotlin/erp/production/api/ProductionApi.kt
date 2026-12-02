package erp.production.api

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/* Linguagem publicada da Produção: modelos de leitura da OS e as interfaces usadas por Planejamento, Terceirização e Painel. */

@Suppress("EnumEntryName")
enum class OrderStatus { draft, released, closed }

/** Peça do roteiro copiada da ficha publicada no momento da criação da OS. */
data class OrderPiece(val name: String, val perKit: Int, val steps: List<String>, val partId: UUID? = null)

/** Intermediário que a OS abastece no estoque, copiado da ficha publicada. */
data class OrderOutput(val materialId: UUID, val materialCode: String, val materialName: String, val unitId: UUID, val unitCode: String)

data class OrderMaterial(
    val materialId: UUID,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perKit: String,
    val required: String,
)

data class OrderView(
    val id: UUID,
    val number: Long,
    val productId: UUID,
    val productCode: String,
    val productName: String,
    val version: Int,
    val quantity: Int,
    val createdAt: Instant,
    val releasedAt: Instant?,
    val pieces: List<OrderPiece>,
    val materials: List<OrderMaterial>,
    val closedAt: Instant? = null,
    val closureReason: String? = null,
    val output: OrderOutput? = null,
    val status: OrderStatus,
)

data class Consumption(val materialId: UUID, val quantity: String)

data class StageReport(
    val requestId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val consumption: Consumption?,
    val actor: String,
    val occurredAt: Instant,
)

data class StageProgress(val stepIndex: Int, val name: String, val available: String, val completed: String)

data class PieceProgress(val pieceIndex: Int, val name: String, val total: String, val steps: List<StageProgress>)

data class MaterialProgress(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val initial: String,
    val consumed: String,
    val remaining: String,
)

data class Execution(
    val orderId: UUID,
    val number: Long,
    val productName: String,
    val quantity: Int,
    val version: Int,
    val pieces: List<PieceProgress>,
    val materials: List<MaterialProgress>,
    val reports: List<StageReport>,
)

data class StageCard(
    val orderId: UUID,
    val orderNumber: Long,
    val pieceIndex: Int,
    val pieceName: String,
    val stepIndex: Int?,
    val quantity: String,
)

data class StageTotal(val stage: String?, val cards: List<StageCard>) {
    val cardCount get() = cards.size

    /** O total de várias OS pode exceder 64 bits. O contrato transmite o inteiro em decimal, como no Kanban. */
    val quantity get() = cards.sumOf { it.quantity.toBigInteger() }.toString()
}

data class FinishedBalance(val received: Int, val remaining: Int, val stock: BigDecimal, val lost: Int = 0)

/** Consultas e bloqueio das OS da fábrica. `lock` roda na transação do chamador e precede os bloqueios de estoque. */
interface ProductionOrders {
    fun list(plant: String): List<OrderView>

    fun get(plant: String, id: UUID): OrderView

    fun lock(plant: String, id: UUID): OrderView

    /** Peças de montagem que passaram pela última etapa do roteiro, por peça cadastrada. */
    fun completedParts(group: GroupId, plant: String): Map<UUID, Long>

    /** Kits já conferidos da OS, depois das recontagens aplicadas. */
    fun receivedKits(plant: String, order: UUID): Int
}

/** Conferência de kits acabados, compartilhada com as entregas de terceiros. */
interface KitReceiving {
    fun balance(plant: String, order: OrderView): FinishedBalance

    /** Na transação do chamador. Recebe kits entregues por terceiros dentro do saldo da OS. */
    fun receiveExternal(plant: String, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String): FinishedBalance
}

/** Colunas do Kanban por etapa. */
fun interface StageTotals {
    fun rows(plant: String): List<StageTotal>
}

/** Implementado pela Terceirização: kits da OS ainda com terceiros. */
fun interface ExternalKitBacklog {
    fun outstandingKits(plant: String, order: UUID): Long
}

/** Implementado por Custos: a estimativa e o custo final das OS de intermediário. */
interface InternalCostGate {
    fun requireEstimate(plant: String, order: UUID)

    fun finalize(plant: String, order: UUID, total: String?)
}
