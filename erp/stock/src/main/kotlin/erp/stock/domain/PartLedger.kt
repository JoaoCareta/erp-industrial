package erp.stock.domain

import erp.shared.kernel.Keyed
import erp.shared.kernel.UnitCost
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.stock.api.planning.PartBalance
import java.util.UUID

enum class PartMoveKind(override val key: String, val physical: Int, val reserved: Int) : Keyed {
    OPENING("opening", 1, 0),
    RESERVE("reserve", 0, 1),
    RELEASE("release", 0, -1),
    LOSS("loss", -1, 0),
    ASSEMBLY("assembly", -1, 0),
    ASSEMBLE_RESERVED("assembleReserved", -1, -1),
    REVERSAL("reversal", 0, 0),

    /** Ajuste para mais: entra pelo custo médio atual. */
    GAIN("gain", 1, 0),

    /** Excedente que o apontamento manda para o estoque. */
    EXCESS("excess", 1, 0),

    /** Reserva automática para uma OS; na pronta, sem efeito físico (a peça segue no saldo pronto). */
    ALLOCATE("allocate", -1, 0),

    /** Devolução da OS no encerramento. */
    GIVE_BACK("giveBack", 1, 0),

    /**
     * Sobra do lote no encerramento da OS (A2-26 (2), decisão de 11/12/2026): as concluídas que os kits dela não levaram e as
     * prontas que ela guardava. Sem efeito físico (já estão na pronta): volta ao oferecível da reserva automática ([given]).
     */
    LEFTOVER("leftover", 0, 0),
    ;

    /** Quanto o movimento de [quantity] peças tira do oferecível da pronta: a reserva automática tira, a sobra da OS devolve. */
    fun given(quantity: Int): Long = when (this) {
        ALLOCATE -> quantity.toLong()
        LEFTOVER -> -quantity.toLong()
        else -> 0
    }

    /** Os de sistema nascem só dos serviços, nunca da rota manual, e se desfazem pela OS. */
    val manual get() = this !in SYSTEM

    /** Vale fora da pronta; os demais (reserva e montagem) só na pronta. */
    val anyStage get() = this in STAGED || !manual

    override fun toString() = key

    companion object {
        private val SYSTEM = setOf(EXCESS, ALLOCATE, GIVE_BACK, LEFTOVER)
        private val STAGED = setOf(OPENING, GAIN, LOSS, REVERSAL)

        /** O tipo de um lançamento manual: os de sistema também são recusados. */
        fun parse(text: String) = ensureNotNull(keyed<PartMoveKind>(text)?.takeIf { it.manual }) { "Tipo de movimento inválido" }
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
    /** Pode mudar o que as OS abertas guardam: a perda de prontas e o estorno de um movimento delas. */
    fun reachesHeld() = stage == null && (kind == PartMoveKind.LOSS || kind == PartMoveKind.REVERSAL)
}

private const val MOVE_CONFLICT = "Confira o saldo, a origem e os dados do movimento"

/** A recusa do estorno que levaria peças da pronta já dadas a uma OS pela reserva automática ([takesGivenParts]). */
internal const val GIVEN_PARTS = "As peças deste lançamento já foram reservadas para uma OS"

/** Número com a palavra no singular ou no plural: "1 pedida", "0 pedidas". */
private fun counted(count: Long, one: String, many: String) = "$count ${if (count == 1L) one else many}"

/**
 * Movimentos de peças, por peça·etapa ([PartMove.stage]; nulo é a pronta). Abertura uma única vez por peça·etapa; fora da
 * pronta só os tipos [PartMoveKind.anyStage]; estorno exige a origem na mesma etapa, devolve exatamente o seu efeito, não
 * pode ser estornado e, se a origem é de sistema, só pela OS ([PartMove.orderId]). O reservado nunca fica negativo e o
 * livre ([PartLedger.move] recebe o saldo da peça·etapa) nunca fica abaixo de zero. Cada evento leva o custo médio depois dele.
 */
class PartLedger(private val events: List<PartEvent>) {
    /** Devolve o evento existente numa repetição idêntica, ou o novo evento a gravar. */
    fun move(move: PartMove, current: PartBalance): Pair<PartEvent, Boolean> {
        events.find { it.id == move.id }?.let {
            ensureNoConflict(
                it.kind == move.kind && it.quantity == move.quantity && it.reason == move.reason && it.origin == move.origin &&
                    it.partId == move.partId && it.stage == move.stage && it.unitCost == move.unitCost && it.orderId == move.orderId,
            ) { MOVE_CONFLICT }
            return it to false
        }
        ensureNoConflict(move.stage == null || move.kind.anyStage) { "Esta operação vale só para peças prontas" }
        val part = events.filter { it.partId == move.partId && it.stage == move.stage }
        ensure((move.kind == PartMoveKind.REVERSAL) == (move.origin != null)) { "Informe a origem somente no estorno" }
        val source = move.origin?.let { origin -> part.find { it.id == origin } ?: conflict(MOVE_CONFLICT) }
        val (physical, reserved) = effect(move, part, source)
        val manual = part.sumOf { it.reserved.toLong() }
        ensureNoConflict(manual + reserved >= 0) {
            val asked = counted(-reserved.toLong(), "pedida", "pedidas")
            "Reserva manual insuficiente: ${counted(manual, "reservada", "reservadas")}, $asked"
        }
        // Antes do livre: a pronta dada a uma OS aberta já saiu dele (A2-26), e a recusa diz o motivo de verdade.
        requireNotGiven(move, source, part, physical)
        val taken = reserved - physical
        ensureNoConflict(current.free - taken >= 0) { shortage(move.kind, current, taken) }
        // Na pronta, perdas e montagens podem levar peças do lote, que não estão nos movimentos: o peso nunca fica negativo.
        val moved = maxOf(0L, part.sumOf { it.physical.toLong() })
        val average = PartCost.after(moved, part.lastOrNull()?.average, physical, move.unitCost, source)
        return PartEvent(
            move.id, move.partId, move.kind, move.quantity, physical, reserved, move.reason, move.origin,
            move.stage, move.unitCost, move.orderId, average,
        ) to true
    }

    /**
     * Das peças prontas da perda [move], as que passam do livre e saem das que as OS abertas guardam ([PartBalance.held]); zero
     * quando o livre basta, quando nem as guardadas bastam ou o livre já está negativo (o [move] recusa) e na repetição.
     */
    fun beyondFree(move: PartMove, current: PartBalance): Int {
        if (move.kind != PartMoveKind.LOSS || move.stage != null || events.any { it.id == move.id }) return 0
        return (move.quantity - current.free).takeIf { it in 1..minOf(current.held, move.quantity.toLong()) }?.toInt() ?: 0
    }

    /** A recusa por falta de livre diz com qual OS as outras peças estão e o que fazer; na perda, as guardadas também valem. */
    private fun shortage(kind: PartMoveKind, current: PartBalance, taken: Int): String {
        val free = counted(current.free, "livre", "livres")
        val asked = counted(taken.toLong(), "pedida", "pedidas")
        if (kind != PartMoveKind.LOSS || current.held == 0L) return "Saldo livre insuficiente: $free, $asked${current.guidance()}"
        val held = "${counted(current.held, "guardada", "guardadas")} (${current.keepers().joinToString()})"
        return "Saldo insuficiente: $free e $held, $asked. Para perder as reservadas ou separadas, desfaça antes a reserva ou a separação"
    }

    /** O estorno ([source]) que tira [physical] da pronta não leva peças já dadas às OS ([takesGivenParts]). */
    private fun requireNotGiven(move: PartMove, source: PartEvent?, part: List<PartEvent>, physical: Int) {
        if (source == null) return
        val given = part.sumOf { it.kind.given(it.quantity) }
        // Sem reserva automática vale só o livre: perdas e montagens do lote podem deixar a soma dos movimentos negativa.
        ensureNoConflict(!takesGivenParts(move.stage, physical, given, part.sumOf { it.physical.toLong() })) { GIVEN_PARTS }
    }

    private fun effect(move: PartMove, part: List<PartEvent>, source: PartEvent?): Pair<Int, Int> = when {
        source != null -> {
            ensureNoConflict(
                source.quantity == move.quantity && source.kind != PartMoveKind.REVERSAL &&
                    part.none { it.origin == source.id },
            ) { MOVE_CONFLICT }
            ensureNoConflict(source.kind.manual || move.orderId != null && move.orderId == source.orderId) {
                "Este movimento se desfaz pela OS"
            }
            -source.physical to -source.reserved
        }
        move.kind == PartMoveKind.OPENING -> {
            ensureNoConflict(part.none { it.kind == PartMoveKind.OPENING }) {
                "O inventário inicial desta peça já foi registrado"
            }
            move.quantity to 0
        }
        move.kind == PartMoveKind.ALLOCATE && move.stage == null -> 0 to 0
        else -> move.kind.physical * move.quantity to move.kind.reserved * move.quantity
    }
}
