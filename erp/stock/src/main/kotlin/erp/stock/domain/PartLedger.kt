package erp.stock.domain

import erp.shared.kernel.Keyed
import erp.shared.kernel.OrderLabel
import erp.shared.kernel.UnitCost
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.PartHolder
import java.util.UUID

enum class PartMoveKind(override val key: String, val physical: Int, val reserved: Int) : Keyed {
    OPENING("opening", 1, 0),
    RESERVE("reserve", 0, 1),
    RELEASE("release", 0, -1),
    LOSS("loss", -1, 0),
    ASSEMBLY("assembly", -1, 0),
    ASSEMBLE_RESERVED("assembleReserved", -1, -1),
    REVERSAL("reversal", 0, 0),

    /** Ajuste para mais: entra pelo custo médio atual. Só nas linhas antigas: quem ajusta hoje lança o [ADJUST]. */
    GAIN("gain", 1, 0),

    /** Ajuste do estoque (ADR 0055), com o efeito no próprio movimento: a quantidade é a diferença, e o físico leva o sinal dela. */
    ADJUST("adjust", 0, 0),

    /** Excedente que o apontamento manda para o estoque. */
    EXCESS("excess", 1, 0),

    /** Reserva automática para uma OS; na pronta, sem efeito físico (a peça segue no saldo pronto). */
    ALLOCATE("allocate", -1, 0),

    /** Devolução da OS no encerramento. */
    GIVE_BACK("giveBack", 1, 0),

    /**
     * Sobra do lote no encerramento da OS: as concluídas que os kits dela não levaram e as prontas que ela guardava. Sem
     * efeito físico (já estão na pronta): volta ao oferecível da reserva automática ([given]).
     */
    LEFTOVER("leftover", 0, 0),
    ;

    /** Quanto o movimento de [quantity] peças tira do oferecível da pronta: a reserva automática tira, a sobra da OS devolve. */
    fun given(quantity: Int): Long = when (this) {
        ALLOCATE -> quantity.toLong()
        LEFTOVER -> -quantity.toLong()
        else -> 0
    }

    /**
     * Os de sistema nascem só dos serviços, nunca da rota manual, e se desfazem pela OS; o ajuste tem rota própria e se corrige com
     * outro ajuste.
     */
    val manual get() = this !in SYSTEM

    /** Diz quantas peças há, em vez de o que aconteceu com elas: só o administrador lança e estorna (ADR 0054). */
    val counting get() = this == OPENING || this == GAIN

    /** Vale fora da pronta; os demais (reserva e montagem) só na pronta. */
    val anyStage get() = this in STAGED || !manual

    override fun toString() = key

    companion object {
        private val SYSTEM = setOf(ADJUST, EXCESS, ALLOCATE, GIVE_BACK, LEFTOVER)
        private val STAGED = setOf(OPENING, GAIN, LOSS, REVERSAL)

        /** O tipo de um lançamento manual: os de sistema também são recusados, e o ajuste para mais, que virou o ajuste do estoque. */
        fun parse(text: String) =
            ensureNotNull(keyed<PartMoveKind>(text)?.takeIf { it.manual && it != GAIN }) { "Tipo de movimento inválido" }
    }
}

data class PartEvent(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val physical: Int,
    val reserved: Int,
    val reason: String,
    val origin: UUID?,
    val stage: String? = null,
    val unitCost: UnitCost? = null,
    val orderId: UUID? = null,
    /** Custo médio da peça·etapa depois deste movimento. */
    val average: UnitCost? = null,
)

/** Soma dos lançamentos manuais de uma peça de um [kind]; no estorno, [reverses] é o tipo da origem. */
data class PartMoveTotal(val kind: PartMoveKind, val reverses: PartMoveKind?, val physical: Long, val reserved: Long)

/** Movimento pedido; [stage] nulo é a pronta. */
data class PartMove(
    val id: UUID,
    val partId: UUID,
    val kind: PartMoveKind,
    val quantity: Int,
    val reason: String,
    val origin: UUID?,
    val stage: String? = null,
    val unitCost: UnitCost? = null,
    val orderId: UUID? = null,
) {
    /** Os movimentos que o [PartLedger] confere: o de mesma chave e, no estorno, a origem. */
    fun keys(): Set<UUID> = setOfNotNull(id, origin)

    /** Pode mudar o que as OS abertas guardam: a perda de prontas e o estorno de um movimento delas. */
    fun reachesHeld() = stage == null && (kind == PartMoveKind.LOSS || kind == PartMoveKind.REVERSAL)

    /** No lançamento manual, a OS ([orderId]) só diz de onde saiu a peça pronta que se perdeu. */
    fun requireOrderOnlyInLoss() =
        ensure(orderId == null || (kind == PartMoveKind.LOSS && stage == null)) { "Informe a OS só na perda de peças prontas" }
}

/** A recusa da etapa que não está nos roteiros vigentes da peça. */
internal const val ABSENT_STAGE = "Etapa ausente no roteiro da peça"

private const val MOVE_CONFLICT = "Confira o saldo, a origem e os dados do movimento"

/** A recusa do estorno que levaria peças da pronta já dadas a uma OS pela reserva automática ([takesGivenParts]). */
internal const val GIVEN_PARTS = "As peças deste lançamento já foram reservadas para uma OS"

/** Número com a palavra no singular ou no plural: "1 pedida", "0 pedidas". */
internal fun counted(count: Long, one: String, many: String) = "$count ${if (count == 1L) one else many}"

/**
 * Movimentos de peças, por peça·etapa ([PartMove.stage]; nulo é a pronta). Abertura uma única vez por peça·etapa; fora da
 * pronta só os tipos [PartMoveKind.anyStage]; estorno exige a origem na mesma etapa, devolve exatamente o seu efeito, não
 * pode ser estornado e, se a origem é de sistema, só pela OS ([PartMove.orderId]). O reservado nunca fica negativo, e nenhum
 * lançamento tira do livre ([PartLedger.move] recebe o saldo da peça·etapa) o que ele não tem: com ele negativo por um ajuste, o que
 * não tira dele continua valendo. Cada evento leva o custo médio depois dele.
 *
 * A história não vem inteira, porque cresce com o uso: [keyed] traz só os movimentos cujo id ou cuja origem é uma das
 * [PartMove.keys] (a repetição, a origem do estorno e o estorno já feito); [totals], a soma de cada peça·etapa, e [averages], o
 * último custo médio dela.
 */
class PartLedger(private val keyed: List<PartEvent>, val totals: List<PartStageTotal>, private val averages: Map<PartStage, UnitCost>) {
    /** O livro depois do [event]: o que o próximo lançamento da mesma transação confere. */
    operator fun plus(event: PartEvent): PartLedger {
        val before = total(event.partId, event.stage)
        val after = before.copy(
            physical = before.physical + event.physical,
            reserved = before.reserved + event.reserved,
            allocated = before.allocated + event.kind.given(event.quantity),
            opened = before.opened || event.kind == PartMoveKind.OPENING,
            writtenOff = before.writtenOff + if (event.kind == PartMoveKind.ADJUST) maxOf(0, -event.physical) else 0,
        )
        val at = PartStage(event.partId, event.stage)
        return PartLedger(keyed + event, totals - before + after, event.average?.let { averages + (at to it) } ?: (averages - at))
    }

    private fun total(part: UUID, stage: String?) =
        totals.find { it.partId == part && it.stage == stage } ?: PartStageTotal(part, stage, 0, 0, 0)

    /** O último custo médio da peça [part] na [stage]; nulo sem custo. */
    fun average(part: UUID, stage: String?): UnitCost? = averages[PartStage(part, stage)]

    private fun repeats(move: PartMove) = keyed.any { it.id == move.id }

    /**
     * A etapa do lançamento está entre as dos roteiros vigentes ([PartStages.requireStage]). A repetição não confere: o roteiro
     * pode ter mudado depois do lançamento que ela repete.
     */
    fun requireStage(move: PartMove, names: List<String>) {
        if (!repeats(move)) PartStages.requireStage(move, names)
    }

    /**
     * O ajuste do administrador (ADR 0055), do [physical] da peça·etapa ao contado: não confere o livre, que pode ficar negativo, e
     * mantém o custo médio de antes, também indo a zero. Vale nas etapas dos roteiros vigentes ([stages]) e nas que já têm movimento.
     * Devolve o evento existente numa repetição idêntica, ou o novo a gravar.
     */
    fun adjust(adjustment: PartAdjustment, stages: List<String>, physical: Long): Pair<PartEvent, Boolean> {
        val (id, part, stage, to) = adjustment
        val reason = adjustment.reason
        keyed.find { it.id == id }?.let {
            val same = it.kind == PartMoveKind.ADJUST && it.partId == part && it.stage == stage && it.reason == reason
            ensureNoConflict(same) { "Chave reutilizada com dados diferentes" }
            return it to false
        }
        val total = total(part, stage)
        ensureNoConflict(stage == null || stage in stages || total in totals) { ABSENT_STAGE }
        to.requireSeen(physical)
        val change = adjustment.change
        val average = average(part, stage)
        return PartEvent(id, part, PartMoveKind.ADJUST, maxOf(change, -change), change, 0, reason, null, stage, average = average) to true
    }

    /**
     * Devolve o evento existente numa repetição idêntica, ou o novo evento a gravar. As [fromOrder] peças que a OS dele solta
     * ([PartLedger.fromOrder]) não saem do livre.
     */
    fun move(move: PartMove, current: PartBalance, fromOrder: Int = 0): Pair<PartEvent, Boolean> {
        keyed.find { it.id == move.id }?.let {
            ensureNoConflict(
                it.kind == move.kind && it.quantity == move.quantity && it.reason == move.reason && it.origin == move.origin &&
                    it.partId == move.partId && it.stage == move.stage && it.unitCost == move.unitCost && it.orderId == move.orderId,
            ) { MOVE_CONFLICT }
            return it to false
        }
        ensureNoConflict(move.stage == null || move.kind.anyStage) { "Esta operação vale só para peças prontas" }
        val total = total(move.partId, move.stage)
        ensure((move.kind == PartMoveKind.REVERSAL) == (move.origin != null)) { "Informe a origem somente no estorno" }
        val source = move.origin?.let { origin -> source(origin, move) ?: conflict(MOVE_CONFLICT) }
        val (physical, reserved) = effect(move, total, source)
        val manual = total.reserved
        ensureNoConflict(manual + reserved >= 0) {
            val asked = counted(-reserved.toLong(), "pedida", "pedidas")
            "Reserva manual insuficiente: ${counted(manual, "reservada", "reservadas")}, $asked"
        }
        // Antes do livre: a pronta dada a uma OS aberta já saiu dele, e a recusa diz o motivo de verdade.
        requireNotGiven(source, total, physical)
        val taken = reserved - physical - fromOrder
        ensureNoConflict(taken <= 0 || current.free - taken >= 0) { shortage(move.kind, current, taken) }
        ensureNoConflict(physical >= 0 || current.physical + physical >= 0) {
            "Estoque insuficiente: ${current.physical} em estoque, ${counted(-physical.toLong(), "pedida", "pedidas")}"
        }
        return PartEvent(
            move.id, move.partId, move.kind, move.quantity, physical, reserved, move.reason, move.origin,
            move.stage, move.unitCost, move.orderId, averageAfter(move, total, physical, source),
        ) to true
    }

    /**
     * O custo médio depois do lançamento [move] de [physical] peças. Na pronta, perdas e montagens podem levar peças do lote, que
     * não estão nos movimentos: o peso nunca fica negativo. Se um ajuste para menos já o deixou em zero, o lançamento sem custo
     * mantém o médio, porque as peças do lote continuam no estoque.
     */
    private fun averageAfter(move: PartMove, total: PartStageTotal, physical: Int, source: PartEvent?): UnitCost? {
        val before = average(move.partId, move.stage)
        val after = PartCost.after(maxOf(0L, total.physical), before, physical, move.unitCost, source)
        val kept = total.writtenOff > 0 && total.physical <= 0 && source?.unitCost == null
        return if (after == null && kept) before else after
    }

    /**
     * Quantas a perda [move] tira do que a OS dela guarda no estoque, entre as [holders] ([inStock]): todas, ou zero na que sai
     * das livres e na repetição.
     */
    fun fromOrder(move: PartMove, holders: List<PartHolder>): Int {
        if (move.kind != PartMoveKind.LOSS || move.orderId == null || repeats(move)) return 0
        val holder = holders.find { it.orderId == move.orderId }
            ?: conflict("A OS escolhida não guarda peças destas: confira o saldo e escolha de novo")
        ensureNoConflict(move.quantity <= holder.quantity) {
            val kept = counted(holder.quantity, "peça destas", "peças destas")
            "A ${OrderLabel.of(holder.number)} guarda $kept, ${counted(move.quantity.toLong(), "pedida", "pedidas")}"
        }
        return move.quantity
    }

    /** A recusa por falta de livre diz com qual OS as outras peças estão e o que fazer; na perda, a peça pode ter saído da OS. */
    private fun shortage(kind: PartMoveKind, current: PartBalance, taken: Int): String {
        val free = "Saldo livre insuficiente: ${counted(current.free, "livre", "livres")}, ${counted(taken.toLong(), "pedida", "pedidas")}"
        if (kind != PartMoveKind.LOSS || current.held == 0L) return "$free${current.guidance()}"
        val held = "${counted(current.held, "guardada", "guardadas")} (${current.keepers().joinToString()})"
        return "$free. $held: se a peça era de uma OS, escolha a OS de onde ela saiu"
    }

    /** O estorno ([source]) que tira [physical] da pronta não leva peças já dadas às OS ([takesGivenParts]). */
    private fun requireNotGiven(source: PartEvent?, total: PartStageTotal, physical: Int) {
        if (source == null) return
        // Sem reserva automática vale só o livre: perdas e montagens do lote podem deixar a soma dos movimentos negativa.
        ensureNoConflict(!takesGivenParts(total.stage, physical, total.allocated, total.physical)) { GIVEN_PARTS }
    }

    /** O movimento [origin], se for da mesma peça·etapa do [move]. */
    private fun source(origin: UUID, move: PartMove) = keyed.find { it.id == origin && it.partId == move.partId && it.stage == move.stage }

    private fun effect(move: PartMove, total: PartStageTotal, source: PartEvent?): Pair<Int, Int> = when {
        source != null -> {
            ensureNoConflict(
                source.quantity == move.quantity && source.kind != PartMoveKind.REVERSAL &&
                    keyed.none { it.origin == source.id },
            ) { MOVE_CONFLICT }
            ensureNoConflict(source.kind != PartMoveKind.ADJUST) { "O ajuste do estoque se corrige com outro ajuste" }
            ensureNoConflict(source.kind.manual || move.orderId != null && move.orderId == source.orderId) {
                "Este movimento se desfaz pela OS"
            }
            -source.physical to -source.reserved
        }
        move.kind == PartMoveKind.OPENING -> {
            ensureNoConflict(!total.opened) {
                "O inventário inicial desta peça já foi registrado"
            }
            move.quantity to 0
        }
        move.kind == PartMoveKind.ALLOCATE && move.stage == null -> 0 to 0
        else -> move.kind.physical * move.quantity to move.kind.reserved * move.quantity
    }
}
