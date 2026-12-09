package erp.stock.api

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import java.util.UUID

/** Saldo de uma peça na fábrica: físico e a parte reservada (manual mais separações em aberto). */
data class PartBalance(val physical: Long = 0, val reserved: Long = 0) {
    val free: Long get() = physical - reserved
}

/** Implementado pela Produção: peças que passaram pela última etapa do roteiro, por peça cadastrada. */
fun interface CompletedParts {
    fun completed(group: GroupId, plant: PlantId): Map<UUID, Long>
}

/**
 * Saldo de peças lido pelo Planejamento para a capacidade e a separação; com [parts], só o delas. É `interface`, não
 * `fun interface`: o Kotlin não aceita valor padrão no método de uma interface funcional.
 */
interface PartStock {
    fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>
}

/** Um lançamento alterou o saldo ou a reserva de uma peça na etapa [stage] (nula é a pronta). */
data class PartMoved(override val plant: PlantId, val partId: UUID, val stage: String? = null) : PlantEvent

/** As [quantity] peças da OS [orderId] que o apontamento [request] pôs no estoque na etapa [stage] (nula é a pronta). */
data class StockedParts(
    val request: UUID,
    val orderId: UUID,
    val partId: UUID,
    val stage: String?,
    val quantity: Int,
    val unitCost: UnitCost?,
)

/** Peças que a Produção põe no estoque ou tira dele. Na transação de quem chama, depois da trava da OS; travam as peças. */
interface PartStockEntries {
    fun stock(plant: PlantId, parts: StockedParts, actor: Actor)

    /**
     * Estorna o apontamento: tira das prontas as [completed] (peça → quantidade concluídas na última etapa) e desfaz a entrada
     * do [excess], com o movimento [reversal]. Recusa quando o livre não cobre o que sai.
     */
    fun reverse(group: GroupId, plant: PlantId, completed: Map<UUID, Long>, excess: StockedParts?, reversal: UUID, actor: Actor)

    /** Devolve no encerramento da OS as [parts] do estoque que ela não usou (`GIVE_BACK`, pelo custo da reserva); publica [PartMoved]. */
    fun giveBack(plant: PlantId, parts: List<StockedParts>, actor: Actor)
}

/**
 * Peças do estoque recebidas por uma OS: [quantity] da peça [pieceIndex] entram na etapa [stepIndex] do roteiro dela (o tamanho
 * do roteiro é a pronta), ao custo da reserva; [movementId] é o movimento do estoque que as reservou.
 */
data class StockPart(val movementId: UUID, val pieceIndex: Int, val stepIndex: Int, val quantity: Int, val unitCost: UnitCost?)

/**
 * Implementado pela Produção (ADR 0002). Na transação de quem chama; a OS já está travada. A caixa dos kits que as peças
 * prontas completam sai na recepção, em nome do [Actor].
 */
interface PartDemand {
    fun receive(group: GroupId, plant: PlantId, order: UUID, parts: List<StockPart>, actor: Actor)
}
