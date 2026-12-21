package erp.production.domain

import erp.production.api.FinishedBalance
import erp.production.api.OrderStatus
import erp.production.api.StageReport
import erp.shared.kernel.Keyed
import erp.shared.kernel.Quantity
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.Separation
import java.util.UUID

private const val RECEIPT_CONFLICT = "Confira a liberação, o saldo da OS e o lote informado"
private const val NOT_FINISHED = "A conferência passa do que a última etapa do roteiro concluiu"

/**
 * A recusa da conferência de kits além do que a última etapa concluiu diz quantos ela ainda tem para conferir (R2-02) e, na OS
 * que mandou kits ao terceiro ([sent]), que eles não voltam a ela (T2-09).
 */
private fun unfinished(left: Long, sent: Boolean) = NOT_FINISHED + (if (sent) " e não foi ao terceiro: " else ": ") + when {
    left <= 0 -> "ela não tem unidade para conferir"
    left == 1L -> "ela tem 1 unidade para conferir"
    else -> "ela tem $left unidades para conferir"
}

/** Conferência física do que a OS produziu: kits acabados ou unidades de intermediário. */
object ReceiptPolicy {
    /** O saldo de uma OS de [ordered] kits: falta o que não foi recebido nem perdido; o excedente conferido não deixa negativo. */
    fun balance(ordered: Int, received: Int, stock: Quantity, lost: Int) =
        FinishedBalance(received, (ordered - received - lost).coerceAtLeast(0), stock, lost, false)

    /** Kits perdidos no roteiro do produto (R2-02): não chegam à conferência, e "Por conferir" não os conta. */
    fun lostKits(order: ProductionOrder, reports: List<StageReport>): Int =
        RoutingProgress.balances(order, reports).getOrNull(order.pieces.size).orEmpty().sumOf { it.lost }.toInt()

    /** Sem intermediário na ficha, a conferência registra só kits aprovados: sem perdas e a partir de 1. */
    fun requireKitEntry(quantity: Int, lost: Int) {
        ensure(lost == 0) { "Perdas nesta conferência exigem um intermediário na ficha" }
        ensure(quantity >= 1) { "Informe um número inteiro a partir de 1" }
    }

    /**
     * Kits que o roteiro interno terminou ([finished]) e ainda não foram conferidos internamente: do conferido ([received]) saem
     * os kits que voltaram de terceiros ([returned]). Sem roteiro do produto, somam-se os que as [separations] montaram com peças
     * do estoque ([SeparatedKits.of]) e saem os mandados na remessa por kit ([ProductionOrder.sentKits]), que levaram as prontas
     * (T2-09: o perdido lá não volta a ser kit); com ele, os separados passam pelo roteiro e só contam embalados (A2-31), e os
     * mandados já saíram da 1ª etapa dele ([RoutingProgress.balances]).
     */
    fun unchecked(order: ProductionOrder, received: Int, returned: Long, separations: List<Separation>, finished: Long): Long {
        val assembled = if (order.productSteps.isEmpty()) SeparatedKits.of(separations) - minOf(order.sentKits, finished) else 0
        return finished + assembled - (received - returned)
    }

    /**
     * O "Por conferir" da OS de kits (T2-12): o que a conferência interna aceita agora, o lote que falta ([remaining]) sem os
     * kits com terceiros ([withPartners]) e até o que o roteiro terminou e ninguém conferiu ([unchecked]).
     */
    fun checkable(remaining: Int, withPartners: Long, unchecked: Long): Long = maxOf(0, minOf(remaining - withPartners, unchecked))

    /**
     * Kits que levam as peças do roteiro da OS, que saem do estoque de peças: os conferidos ([received]) sem os que voltaram de
     * terceiros ([returned]) e mais os mandados a terceiros na remessa por kit ([sent], lotes e complementos: levam as prontas da
     * OS como os conferidos, R1-07, decisão de 11/12/2026), menos os que as conferências das [separations] levaram, que saem
     * por elas, também os que o terceiro devolveu. Com roteiro do produto, vale o maior entre essa conta e os que a 1ª etapa
     * dele tomou ([taken]) mais os mandados: o kit tomado, conferido ou não, não volta a ser peças soltas, nem a conferência
     * corrigida para menos as devolve (A2-30, R2-07); dos tomados saem os das separações ([SeparatedKits.used]), que levam as
     * peças delas.
     */
    fun routed(received: Int, returned: Long, separations: List<Separation>, taken: Long, sent: Long): Long {
        val checked = received - returned - separations.sumOf { it.consumed.toLong() - it.lost } + sent
        val assembled = if (taken > 0) taken - SeparatedKits.used(separations, taken).values.sum() + sent else 0
        return maxOf(0, checked, assembled)
    }

    /**
     * Kits que a 1ª etapa do roteiro do produto tomou, pelo apontado em cada etapa ([progress]): os concluídos e os perdidos nela,
     * que levam as peças junto (R2-03); sem roteiro do produto, nenhum: o kit se forma na conferência.
     */
    fun taken(order: ProductionOrder, progress: List<StepTotal>): Long = progress
        .filter { order.productSteps.isNotEmpty() && it.piece == order.pieces.size && it.step == 0 }.sumOf { it.amount + it.lost }

    /**
     * [routed] de cada uma das [orders], com o conferido ([received]), as devoluções ([returned]), os kits mandados a terceiros
     * ([sent]), as [separations] e o apontado em cada etapa ([progress]) dela; a OS que falta num mapa conta zero nele.
     */
    fun routed(
        orders: List<ProductionOrder>,
        received: Map<UUID, Int>,
        returned: Map<UUID, Long>,
        sent: Map<UUID, Long>,
        separations: Map<UUID, List<Separation>>,
        progress: Map<UUID, List<StepTotal>>,
    ): Map<UUID, Long> = orders.associate { order ->
        order.id to routed(
            received.getOrDefault(order.id, 0),
            returned.getOrDefault(order.id, 0L),
            separations.getOrDefault(order.id, emptyList()),
            taken(order, progress.getOrDefault(order.id, emptyList())),
            sent.getOrDefault(order.id, 0L),
        )
    }

    /** Intermediário: o que o roteiro terminou ([finished]) além do que as conferências [entries] aprovaram e perderam. */
    fun unchecked(entries: List<IntermediateCheck>, finished: Long): Long = finished - entries.sumOf { it.quantity.toLong() + it.lost }

    /**
     * Kits acabados. Devolve falso quando a mesma chave já conferiu a mesma quantidade. Entradas internas não ocupam
     * o saldo reservado para os kits que ainda estão com terceiros e não passam de [unchecked], os kits que o roteiro
     * interno terminou ou que a separação montou com peças do estoque e ainda não foram conferidos (auditoria N1).
     */
    fun acceptsKits(
        order: ProductionOrder,
        quantity: Int,
        previous: Int?,
        remaining: Int,
        withPartners: () -> Long,
        external: Boolean,
        unchecked: () -> Long = { Long.MAX_VALUE },
    ): Boolean {
        ensureNoConflict(!order.producesIntermediate && quantity >= 1) { RECEIPT_CONFLICT }
        if (previous == quantity) return false
        ensureNoConflict(previous == null && order.status == OrderStatus.RELEASED && quantity <= remaining) { RECEIPT_CONFLICT }
        if (!external) {
            ensureNoConflict(quantity <= remaining - withPartners()) { RECEIPT_CONFLICT }
            val left = unchecked()
            ensureNoConflict(quantity <= left) { unfinished(left, order.sentKits > 0) }
        }
        return true
    }

    /**
     * Intermediário: aprovadas e perdidas somadas não passam do lote nem de [finished], o que o roteiro terminou.
     * Devolve falso numa repetição idêntica.
     */
    fun acceptsIntermediate(
        order: ProductionOrder,
        request: UUID,
        quantity: Int,
        lost: Int,
        entries: List<IntermediateCheck>,
        finished: Long = Long.MAX_VALUE,
        excess: Long = 0,
    ): Boolean {
        val checked = quantity.toLong() + lost
        ensure(checked > 0) { "Informe a quantidade aprovada ou a perda da conferência" }
        entries.find { it.id == request }?.let {
            ensureNoConflict(it.quantity == quantity && it.lost == lost) { RECEIPT_CONFLICT }
            return false
        }
        val previous = entries.sumOf { it.quantity.toLong() + it.lost }
        ensureNoConflict(order.status == OrderStatus.RELEASED && checked + previous <= order.quantity + excess) { RECEIPT_CONFLICT }
        ensureNoConflict(checked + previous <= finished) { NOT_FINISHED }
        return true
    }
}

enum class RecountState(override val key: String) : Keyed {
    PENDING("pending"),
    APPLIED("applied"),

    /** A divergência aberta que a recontagem refeita da mesma conferência substituiu, sem mexer no saldo (T2-11). */
    REPLACED("replaced"),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<RecountState>(text)) { "Estado da correção inválido" }
    }
}

private const val RECOUNT_CONFLICT = "Confira a revisão, a pendência e o saldo"

/**
 * Recontagem de uma conferência de kits. Quando o disponível não absorve uma redução, a diferença fica retida (`pending`)
 * até a resolução; caso contrário, aplica-se de imediato.
 */
data class KitRecount(
    val receiptId: UUID,
    val revision: Int,
    val prior: Int,
    val counted: Int,
    val reason: String,
    val state: RecountState,
    val resolution: String?,
) {
    val delta get() = counted - prior

    /** A recontagem acrescenta kits à conta de acabados; senão, tira [removed]. */
    fun adds() = delta > 0

    /** Os kits que a redução tira da conta de acabados, ou retém enquanto pendente. */
    fun removed() = maxOf(-delta, 0)

    fun requireSameRequest(receiptId: UUID, revision: Int, counted: Int, reason: String) = ensureNoConflict(
        this.receiptId == receiptId && this.revision == revision && this.counted == counted && this.reason == reason,
    ) { RECOUNT_CONFLICT }

    /** Os kits que a divergência aberta ainda espera no saldo sem reserva ([unreserved]) do produto para conciliar (A2-27). */
    fun missing(unreserved: Long): Long = if (state == RecountState.PENDING) maxOf(0, removed() - unreserved) else 0

    /**
     * Devolve falso quando a recontagem já foi aplicada com a mesma resolução; a recusa diz quantos kits faltam no saldo, ou que
     * a recontagem refeita já fechou a divergência (T2-11).
     */
    fun resolves(reason: String, unreserved: Long): Boolean {
        ensureNoConflict(state != RecountState.REPLACED) { "A recontagem foi refeita, e esta divergência já está fechada" }
        if (state == RecountState.APPLIED) {
            ensureNoConflict(reason == resolution) { RECOUNT_CONFLICT }
            return false
        }
        val missing = missing(unreserved)
        ensureNoConflict(missing == 0L) {
            val lacking = if (missing == 1L) "falta 1 unidade" else "faltam $missing unidades"
            "Para conciliar, o saldo do produto precisa cobrir ${removed()} unidades e cobre $unreserved: $lacking"
        }
        return true
    }

    companion object {
        /**
         * Abre a recontagem da conferência na revisão informada, sem ultrapassar o lote menos os kits com terceiros
         * ([capacity]); cada recusa diz o motivo.
         */
        fun open(
            line: ReceiptRevision,
            revision: Int,
            counted: Int,
            reason: String,
            receivedTotal: Long,
            capacity: Long,
            available: Long,
        ): KitRecount {
            val delta = counted - line.effective
            ensureNoConflict(line.revision == revision) { "Esta conferência já foi corrigida; consulte a revisão atual" }
            ensureNoConflict(delta != 0) { "A quantidade recontada é igual à vigente desta conferência" }
            ensureNoConflict(receivedTotal + delta <= capacity) {
                "A correção passa do lote da OS: as conferências somariam ${receivedTotal + delta} de no máximo $capacity unidades"
            }
            val state = if (available + delta < 0) RecountState.PENDING else RecountState.APPLIED
            return KitRecount(line.id, revision, line.effective, counted, reason, state, null)
        }
    }
}

/** Conferência de intermediário já registrada: aprovadas e perdidas. */
data class IntermediateCheck(val id: UUID, val quantity: Int, val lost: Int)

/**
 * Conferência de kits com a quantidade vigente após as recontagens; [actor] e [receivedAt] dizem quem conferiu e quando, para a
 * correção.
 */
data class ReceiptRevision(
    val id: UUID,
    val quantity: Int,
    val effective: Int,
    val revision: Int,
    val actor: String? = null,
    val receivedAt: String? = null,
) {
    /** A recontagem na [revision] vista que volta ao número vigente: com a divergência aberta, só a fecha (T2-11). */
    fun restoredBy(revision: Int, counted: Int) = this.revision == revision && effective == counted
}
