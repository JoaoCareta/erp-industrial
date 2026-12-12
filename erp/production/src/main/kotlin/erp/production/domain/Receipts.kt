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

/** A recusa da conferência de kits além do que a última etapa concluiu diz quantos ela ainda tem para conferir (R2-02). */
private fun unfinished(left: Long) = "$NOT_FINISHED: " + when {
    left <= 0 -> "ela não tem kit para conferir"
    left == 1L -> "ela tem 1 kit para conferir"
    else -> "ela tem $left kits para conferir"
}

/**
 * A separação do Planejamento na OS com roteiro do produto (A2-31): os kits separados entram na 1ª etapa dele
 * ([RoutingProgress.balances]), passam pelo roteiro como os da OS e só chegam à conferência embalados. Sem roteiro do produto, a
 * separação monta o kit e ele vai direto à conferência ([ReceiptPolicy.unchecked]). A separação grava o que a OS tinha quando foi
 * feita (R2-07): as prontas que tirou dela ([Separation.held]) e os kits que a 1ª etapa já tinha tomado
 * ([Separation.assembledBefore]); a OS lê as separações dela em [ProductionOrder.separations].
 */
object SeparatedKits {
    /** Os kits das [separations]: a ativa inteira, a cancelada no que chegou a conferir. */
    fun of(separations: List<Separation>): Long = separations.sumOf { kits(it) }

    private fun kits(separation: Separation) = (if (separation.cancelled) separation.consumed else separation.quantity).toLong()

    /**
     * Os kits de cada uma das [separations] que a 1ª etapa do roteiro do produto já tomou, dos [taken] por ela (R2-07): ela toma
     * primeiro os kits separados que esperam nela, mas só os que tomou depois de a separação existir, na ordem das separações.
     */
    fun used(separations: List<Separation>, taken: Long): Map<UUID, Long> {
        var end = 0L
        return separations.filter { kits(it) > 0 }.associate { separation ->
            val start = maxOf(separation.assembledBefore.toLong(), end)
            end = start + kits(separation)
            separation.id to (taken - start).coerceIn(0, kits(separation))
        }
    }

    /**
     * As prontas da peça [index] da OS que as [separations] tiraram dela (R2-07): as da ativa, e as dos kits que a cancelada
     * conferiu. Elas não fecham kits da OS nem ficam guardadas para ela; a OS antiga sem a peça gravada não tem.
     */
    fun held(order: ProductionOrder, separations: List<Separation>, index: Int): Long {
        val piece = order.pieces[index]
        val part = piece.partId ?: return 0
        return separations.sumOf {
            val held = (it.held[part] ?: 0).toLong()
            if (it.cancelled) minOf(held, it.consumed.toLong() * piece.perKit) else held
        }
    }

    /** A 1ª etapa do roteiro do produto ([steps]) com os kits [entering] das separações que ainda esperam nela ("N do estoque"). */
    internal fun waiting(order: ProductionOrder, entering: Long, steps: List<StepBalance>): List<StepBalance> {
        val first = steps.first()
        val waiting = entering - used(order.separations, taken(first)).values.sum()
        return listOf(first.copy(fromStock = waiting.coerceIn(0, maxOf(0, first.available)))) + steps.drop(1)
    }

    /**
     * Os [kits] novos, com as prontas [held] que tiram da OS, cabem na 1ª etapa do produto: no lote, além do que as peças da OS
     * fecham e as separações dela já trouxeram. Devolve os kits que a 1ª etapa já tomou; sem roteiro do produto, zero.
     */
    fun requireSeparable(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>): Int {
        val taken = entry(order, reports)?.let(::taken)?.toInt() ?: return 0
        val room = room(order, reports, kits, held, taken)
        ensureNoConflict(room >= kits) {
            val step = "A etapa ${order.productSteps.first().name}"
            when (room) {
                0L -> "$step já tem os kits do lote inteiro desta OS"
                1L -> "$step só recebe mais 1 kit nesta OS"
                else -> "$step só recebe mais $room kits nesta OS"
            }
        }
        return taken
    }

    /**
     * Os kits que a separação ainda leva à [order] (R2-02): o maior número que cabe na 1ª etapa do produto, com as prontas que a
     * OS guarda ([held]) tiradas primeiro, como faz a separação; sem roteiro do produto, o lote. O kit perdido no roteiro e o que
     * a 1ª etapa tomou não voltam a caber, mesmo com a conferência corrigida para menos.
     */
    fun room(order: ProductionOrder, reports: List<StageReport>, held: Map<UUID, Long>): Int {
        val taken = entry(order, reports)?.let(::taken)?.toInt() ?: return order.quantity

        // Cada kit a mais tira da OS no máximo as prontas de um kit, que fechariam no máximo 1 kit: cabe até um ponto, e depois não.
        fun fits(kits: Int) = kits <= room(order, reports, kits, fromHeld(order, kits, held), taken)
        var (low, high) = 0 to order.quantity
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (fits(middle)) low = middle else high = middle - 1
        }
        return low
    }

    /** O lugar na 1ª etapa do produto com os [kits] novos, que tiram [held] da OS: o lote menos o que as peças da OS fecham. */
    private fun room(order: ProductionOrder, reports: List<StageReport>, kits: Int, held: Map<UUID, Int>, taken: Int): Long {
        val after = order.withSeparations(order.separations + Separation(UUID(0, 0), kits, 0, false, taken, held))
        return maxOf(0, order.quantity - RoutingProgress.kits(after, reports) - of(order.separations))
    }

    /** As prontas que a separação de [kits] tira da OS: das que ela guarda ([held]), até as dos kits, por peça. */
    private fun fromHeld(order: ProductionOrder, kits: Int, held: Map<UUID, Long>): Map<UUID, Int> = order.pieces
        .mapNotNull { piece -> piece.partId?.let { it to minOf(held.getOrDefault(it, 0L), kits.toLong() * piece.perKit).toInt() } }.toMap()

    /**
     * Cancelar a separação [id] da [order] tira da 1ª etapa do produto os kits que ela ainda não entregou: a etapa não pode ter
     * tomado nenhum kit dela (R2-07) e precisa ter os outros parados.
     */
    fun requireCancellable(order: ProductionOrder, reports: List<StageReport>, id: UUID) {
        val entry = entry(order, reports) ?: return
        val cancelled = order.withSeparations(order.separations.map { if (it.id == id) it.copy(cancelled = true) else it })
        val after = RoutingProgress.balances(cancelled, reports)[order.pieces.size].first()
        ensureNoConflict(used(order.separations, taken(entry)).getOrDefault(id, 0L) == 0L && after.available >= 0) {
            "A etapa ${order.productSteps.first().name} já usou kits desta separação: estorne os apontamentos dela antes de cancelar"
        }
    }

    /**
     * Dos [kits] de uma conferência (ou do acréscimo da recontagem), os que podem ser das separações da [order]: sem roteiro do
     * produto, todos; com ele, só os kits separados que a 1ª etapa já tomou e nenhuma conferência levou (R2-07).
     */
    fun checkable(order: ProductionOrder, reports: List<StageReport>, kits: Int): Int {
        val entry = entry(order, reports) ?: return kits
        val used = used(order.separations, taken(entry))
        val open = order.separations.filterNot { it.cancelled }.sumOf { maxOf(0, used.getOrDefault(it.id, 0L) - it.consumed) }
        return minOf(kits.toLong(), open).toInt()
    }

    /** Os kits que a 1ª etapa do produto ([step]) tomou: os concluídos e os perdidos nela (R2-03). */
    private fun taken(step: StepBalance) = step.done + step.lost

    /** A 1ª etapa do roteiro do produto; nula sem ele. */
    private fun entry(order: ProductionOrder, reports: List<StageReport>) =
        RoutingProgress.balances(order, reports).getOrNull(order.pieces.size)?.firstOrNull()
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
     * do estoque ([SeparatedKits.of]); com ele, os separados passam pelo roteiro e só contam embalados (A2-31).
     */
    fun unchecked(order: ProductionOrder, received: Int, returned: Long, separations: List<Separation>, finished: Long): Long =
        finished + (if (order.productSteps.isEmpty()) SeparatedKits.of(separations) else 0) - (received - returned)

    /**
     * Kits que levam as peças do roteiro da OS, que saem do estoque de peças: os conferidos ([received]) sem os que voltaram de
     * terceiros ([returned]) e mais os mandados a terceiros na remessa por kit ([sent], lotes e complementos: levam as prontas da
     * OS como os conferidos, R1-07, decisão de 11/12/2026), menos os que as [separations] montaram, que saem por elas, também os
     * que o terceiro devolveu. Com roteiro do produto, vale o maior entre essa conta e os que a 1ª etapa dele tomou ([taken])
     * mais os mandados: o kit tomado, conferido ou não, não volta a ser peças soltas, nem a conferência corrigida para menos as
     * devolve (A2-30, R2-07); dos tomados saem os das separações ([SeparatedKits.used]), que levam as peças delas.
     */
    fun routed(received: Int, returned: Long, separations: List<Separation>, taken: Long, sent: Long): Long {
        val checked = received - returned - separations.sumOf { it.consumed.toLong() } + sent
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
            ensureNoConflict(quantity <= left) { unfinished(left) }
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
