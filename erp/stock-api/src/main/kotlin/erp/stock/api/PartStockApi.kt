package erp.stock.api

import com.fasterxml.jackson.annotation.JsonIgnore
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.OrderLabel
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.UnitCost
import java.time.Instant
import java.util.UUID

/**
 * Saldo de uma peça na fábrica: físico e a parte reservada (manual, separações em aberto e as que as OS abertas guardam). Das
 * guardadas, as [unbacked] já tinham saído do estoque, separadas ou montadas antes de a OS as guardar: não contam na reserva.
 * [holders] dá quantas cada OS guarda, pelo número dela, para a recusa dizer onde a peça está.
 */
data class PartBalance(
    val physical: Long = 0,
    val reserved: Long = 0,
    val unbacked: Long = 0,
    val holders: Map<Long, Long> = emptyMap(),
) {
    val free: Long get() = physical - reserved

    /** As que as OS abertas guardam e seguem no estoque: a perda confirmada as leva quando o livre não basta. */
    val held: Long get() = backed(holders.values.sum())

    /** O saldo depois que as OS abertas soltam [quantity] das que guardam. */
    fun released(quantity: Int) = copy(reserved = reserved - quantity)

    /** O rótulo das OS que guardam a peça no estoque, fora a [own], a que pede. */
    fun keepers(own: Long? = null): List<String> =
        if (held > 0) holders.keys.filter { it != own }.sorted().map(OrderLabel::of) else emptyList()

    /** O fim da recusa por falta de livre: com qual OS as outras peças estão e o que fazer; vazio quando nenhuma as guarda. */
    fun guidance(own: Long? = null): String {
        val orders = keepers(own)
        return when (orders.size) {
            0 -> ""
            1 -> ". A ${orders.single()} guarda peças destas: separe os produtos dela no Planejamento ou encerre-a, e a sobra fica livre"
            else ->
                ". As ${orders.joinToString()} guardam peças destas: separe os produtos delas no Planejamento ou encerre-as, " +
                    "e a sobra fica livre"
        }
    }

    /** Das [held] que uma OS guarda, as que seguem no estoque. */
    fun backed(held: Long): Long = maxOf(0, held - unbacked)
}

/** Implementado pela Produção: por peça cadastrada, as que as OS concluíram e as que os kits delas já levaram. */
fun interface CompletedParts {
    fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts>
}

/**
 * As peças de uma peça cadastrada nas OS: as [completed] na última etapa do roteiro e as [assembled] nos kits do roteiro da
 * própria OS, conferidos ou, com roteiro do produto, embalados, que saem do estoque de peças; as que cada OS aberta guarda
 * ([holders], pelo número dela), concluídas nela ou recebidas prontas do estoque e que os kits dela ainda não levaram,
 * reservadas para ela; e as [separated], dos kits separados que a 1ª etapa do roteiro do produto tomou sem conferência nem
 * perda: saem da reserva da separação para as usadas na montagem, como as do kit mandado ao terceiro (R2-07, decisão de
 * 11/12/2026).
 */
data class OrderParts(
    val completed: Long = 0,
    val assembled: Long = 0,
    val holders: Map<Long, Long> = emptyMap(),
    val separated: Long = 0,
) {
    val held: Long get() = holders.values.sum()
}

/** As [quantity] peças [partId] que a perda [movement] leva das que as OS abertas guardam. */
data class HeldLoss(val partId: UUID, val movement: UUID, val quantity: Int)

/**
 * Implementado pela Produção (ADR 0002): a peça que quebra enquanto uma OS aberta a guarda. A OS passa a guardar menos, e as
 * unidades dela que dependiam da peça deixam de fechar. Na transação de quem chama; as OS travam antes das peças.
 */
interface HeldParts {
    /**
     * Trava as OS abertas que guardam a peça [part] ou, no estorno da perda [origin], as que a perderam nela, e as devolve da
     * liberada há mais tempo à mais nova.
     */
    fun lock(group: GroupId, plant: PlantId, part: UUID, origin: UUID?): List<UUID>

    /** Tira a [loss] das [orders] já travadas, da liberada por último à mais antiga; devolve quantas saíram de cada uma. */
    fun lose(group: GroupId, plant: PlantId, loss: HeldLoss, orders: List<UUID>): Map<UUID, Int>

    /** Devolve às [orders] já travadas o que a perda [loss] tirou delas, com a chave [reversal] do estorno; quantas voltam a cada uma. */
    fun restore(plant: PlantId, loss: UUID, reversal: UUID, orders: List<UUID>): Map<UUID, Int>
}

/**
 * Implementado pela Produção (ADR 0002): o número de cada OS da fábrica entre [ids], para o extrato do material e o histórico
 * da peça dizerem qual OS liberou a reserva ou recebeu as peças. A OS de outra fábrica fica fora do mapa.
 */
fun interface OrderNumbers {
    fun numbers(plant: PlantId, ids: Set<UUID>): Map<UUID, Long>
}

/**
 * Saldo de peças lido pelo Planejamento para a capacidade e a separação; com [parts], só o delas. É `interface`, não
 * `fun interface`: o Kotlin não aceita valor padrão no método de uma interface funcional.
 */
interface PartStock {
    fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>
}

/** Um lançamento alterou o saldo ou a reserva de uma peça na etapa [stage] (nula é a pronta); depois do commit, a peça é oferecida. */
data class PartMoved(override val plant: PlantId, val group: GroupId, val partId: UUID, val stage: String? = null) : PlantEvent

/** A reserva automática deu à OS [orderId] peças [partId] do estoque. */
data class StockPartsAllocated(override val plant: PlantId, val orderId: UUID, val partId: UUID) : PlantEvent

/** A etapa [stepIndex] da rota da OS em que entra a peça parada no estoque em [stage] (nula é a pronta). */
data class StageTarget(val stage: String?, val stepIndex: Int)

/** O lote ainda não iniciado ([quantity]) da peça [pieceIndex] da OS [orderId], com os alvos [targets] na ordem de preferência. */
data class StockNeed(val orderId: UUID, val pieceIndex: Int, val partId: UUID, val quantity: Int, val targets: List<StageTarget>)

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
    fun stock(group: GroupId, plant: PlantId, parts: StockedParts, actor: Actor)

    /**
     * Estorna o apontamento: tira das prontas as [completed] (peça → quantidade concluídas na última etapa) e desfaz a entrada
     * do [excess], com o movimento [reversal]. Recusa quando o livre, com as que a OS do apontamento guarda ([held]), não cobre
     * o que sai.
     */
    fun reverse(
        group: GroupId,
        plant: PlantId,
        completed: Map<UUID, Long>,
        excess: StockedParts?,
        reversal: UUID,
        actor: Actor,
        held: Map<UUID, Long> = emptyMap(),
    )

    /**
     * No encerramento da OS, devolve as [parts] do estoque que ela não usou (`GIVE_BACK`, pelo custo da reserva) e lança a sobra
     * do lote, as [leftovers] (`LEFTOVER`, na pronta), que a reserva automática passa a oferecer; publica [PartMoved].
     */
    fun giveBack(group: GroupId, plant: PlantId, parts: List<StockedParts>, actor: Actor, leftovers: List<StockedParts> = emptyList())

    /** Reserva às [needs], na ordem delas, o oferecível de cada peça·etapa (`ALLOCATE`); devolve as peças de cada OS. */
    fun offer(group: GroupId, plant: PlantId, needs: List<StockNeed>, actor: Actor): Map<UUID, List<StockPart>>

    /**
     * As peças que [offer] daria agora a cada uma das [needs], sem travar nem gravar: a prévia da liberação. Nenhuma tem
     * movimento (o id zerado) nem custo.
     */
    fun offerable(group: GroupId, plant: PlantId, needs: List<StockNeed>): Map<UUID, List<StockPart>>
}

/**
 * Peças do estoque recebidas por uma OS: [quantity] da peça [pieceIndex] entram na etapa [stepIndex] do roteiro dela (o tamanho
 * do roteiro é a pronta), ao custo da reserva; [movementId] é o movimento do estoque que as reservou, e [receivedAt], a hora em
 * que a OS as recebeu, nula nas recebidas antes de a OS gravar a hora.
 */
data class StockPart(
    val movementId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val unitCost: UnitCost?,
    @get:JsonIgnore val receivedAt: Instant? = null,
)

/**
 * Implementado pela Produção (ADR 0002). Na transação de quem chama; as OS já estão travadas. Cada OS recebe as suas [StockPart]
 * (OS → peças), de uma vez; a caixa dos kits que as peças prontas completam sai na recepção, em nome do [Actor].
 */
interface PartDemand {
    fun receive(group: GroupId, plant: PlantId, parts: Map<UUID, List<StockPart>>, actor: Actor)

    /** Trava, em ordem de liberação, as OS liberadas e abertas cuja peça [part] passa pela etapa [stage] e devolve o que pedem. */
    fun lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed>
}
