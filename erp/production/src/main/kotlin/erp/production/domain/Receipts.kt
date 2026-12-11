package erp.production.domain

import erp.production.api.OrderStatus
import erp.production.api.StageReport
import erp.shared.kernel.Keyed
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.Separation
import java.util.UUID

private const val RECEIPT_CONFLICT = "Confira a liberação, o saldo da OS e o lote informado"
private const val NOT_FINISHED = "A conferência passa do que a última etapa do roteiro concluiu"

/**
 * A separação do Planejamento na OS com roteiro do produto (A2-31): os kits separados entram na 1ª etapa dele
 * ([RoutingProgress.balances]), passam pelo roteiro como os da OS e só chegam à conferência embalados. Sem roteiro do produto, a
 * separação monta o kit e ele vai direto à conferência ([ReceiptPolicy.unchecked]).
 */
object SeparatedKits {
    /** Os kits das [separations]: a ativa inteira, a cancelada no que chegou a conferir. */
    fun of(separations: List<Separation>): Long = separations.sumOf { (if (it.cancelled) it.consumed else it.quantity).toLong() }

    /** Os [kits] novos cabem na 1ª etapa do produto: o lote menos o que as peças da OS e as [separations] já trouxeram. */
    fun requireSeparable(order: ProductionOrder, reports: List<StageReport>, separations: List<Separation>, kits: Int) {
        val before = entry(order.withSeparations(separations), reports)?.fromStock ?: return
        val after = entry(order.withSeparations(separations + Separation(UUID(0, 0), kits, 0, false)), reports)?.fromStock ?: return
        ensureNoConflict(after - before == kits.toLong()) {
            val step = "A etapa ${order.productSteps.first().name}"
            when (val room = after - before) {
                0L -> "$step já tem os kits do lote inteiro desta OS"
                1L -> "$step só recebe mais 1 kit nesta OS"
                else -> "$step só recebe mais $room kits nesta OS"
            }
        }
    }

    /** Cancelar a separação [id] tira da 1ª etapa do produto os kits que ela ainda não entregou: a etapa precisa tê-los parados. */
    fun requireCancellable(order: ProductionOrder, reports: List<StageReport>, separations: List<Separation>, id: UUID) {
        val after = separations.map { if (it.id == id) it.copy(cancelled = true) else it }
        val entry = entry(order.withSeparations(after), reports) ?: return
        ensureNoConflict(entry.available >= 0) {
            "A etapa ${order.productSteps.first().name} já usou kits desta separação: estorne os apontamentos dela antes de cancelar"
        }
    }

    /** A 1ª etapa do roteiro do produto; nula sem ele. */
    private fun entry(order: ProductionOrder, reports: List<StageReport>) =
        RoutingProgress.balances(order, reports).getOrNull(order.pieces.size)?.firstOrNull()
}

/** Conferência física do que a OS produziu: kits acabados ou unidades de intermediário. */
object ReceiptPolicy {
    /** Sem intermediário na ficha, a conferência registra só kits aprovados: sem perdas e a partir de 1. */
    fun requireKitEntry(quantity: Int, lost: Int) {
        ensure(lost == 0) { "Perdas nesta conferência exigem um intermediário na ficha" }
        ensure(quantity >= 1) { "Informe um número inteiro a partir de 1" }
    }

    /**
     * Kits que o roteiro interno terminou ([finished]) e ainda não foram conferidos internamente: do conferido ([received]) saem
     * os kits que voltaram de terceiros ([returned]). Sem roteiro do produto, somam-se os que as [separations] montaram com peças
     * do estoque ([SeparatedKits.of]); com ele, os separados passam pelo roteiro e só contam embalados (A2-31).
     */
    fun unchecked(order: ProductionOrder, received: Int, returned: Long, separations: List<Separation>, finished: Long): Long =
        finished + (if (order.productSteps.isEmpty()) SeparatedKits.of(separations) else 0) - (received - returned)

    /**
     * Kits que o roteiro da própria OS montou, e cujas peças saem do estoque de peças: os conferidos ([received]) sem os que
     * voltaram de terceiros ([returned]) e os que as [separations] montaram, que saem por elas; e, com roteiro do produto, os que
     * a última etapa dele embalou ([packed]), conferidos ou não: a conferência corrigida para menos devolve o kit a "por
     * conferir", e as peças dele não voltam a ser soltas (A2-30). Dos embalados saem os que vieram das separações, que levam as
     * peças delas (A2-31).
     */
    fun routed(received: Int, returned: Long, separations: List<Separation>, packed: Long): Long =
        maxOf(0, received - returned - separations.sumOf { it.consumed.toLong() }, packed - SeparatedKits.of(separations))

    /**
     * Kits que a última etapa do roteiro do produto terminou, pelo concluído em cada etapa ([progress]); sem roteiro do produto,
     * nenhum: o kit se forma na conferência.
     */
    fun packed(order: ProductionOrder, progress: List<StepTotal>): Long =
        progress.filter { it.piece == order.pieces.size && it.step == order.productSteps.lastIndex }.sumOf { it.amount }

    /**
     * [routed] de cada uma das [orders], com o conferido ([received]), as devoluções ([returned]), as [separations] e o concluído
     * em cada etapa ([progress]) dela.
     */
    fun routed(
        orders: List<ProductionOrder>,
        received: Map<UUID, Int>,
        returned: Map<UUID, Long>,
        separations: Map<UUID, List<Separation>>,
        progress: Map<UUID, List<StepTotal>>,
    ): Map<UUID, Long> = orders.associate { order ->
        val packed = packed(order, progress[order.id].orEmpty())
        order.id to routed(received[order.id] ?: 0, returned[order.id] ?: 0, separations[order.id].orEmpty(), packed)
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
            ensureNoConflict(quantity <= unchecked()) { NOT_FINISHED }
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

    /** Devolve falso quando a recontagem já foi aplicada com a mesma resolução; a recusa diz quantos kits faltam no saldo. */
    fun resolves(reason: String, unreserved: Long): Boolean {
        if (state == RecountState.APPLIED) {
            ensureNoConflict(reason == resolution) { RECOUNT_CONFLICT }
            return false
        }
        val missing = missing(unreserved)
        ensureNoConflict(missing == 0L) {
            val lacking = if (missing == 1L) "falta 1 kit" else "faltam $missing kits"
            "Para conciliar, o saldo do produto precisa cobrir ${removed()} kits e cobre $unreserved: $lacking"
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
                "A correção passa do lote da OS: as conferências somariam ${receivedTotal + delta} de no máximo $capacity kits"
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
)

fun recountConflict(): Nothing = conflict(RECOUNT_CONFLICT)
