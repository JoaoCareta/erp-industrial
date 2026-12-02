package erp.planning.domain

import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import java.util.UUID

/** Saldo de uma peça na fábrica: físico e a parte reservada para separações ou movimentos manuais. */
data class PartBalance(val physical: Long = 0, val reserved: Long = 0) {
    val free get() = physical - reserved
}

@Suppress("EnumEntryName")
enum class PartMoveKind(val physical: Int, val reserved: Int) {
    opening(1, 0),
    reserve(0, 1),
    release(0, -1),
    loss(-1, 0),
    assembly(-1, 0),
    assembleReserved(-1, -1),
    reversal(0, 0),
    ;

    companion object {
        fun parse(text: String) = ensureNotNull(entries.find { it.name == text }) { "Tipo de movimento inválido" }
    }
}

data class PartEvent(
    val id: UUID,
    val partId: UUID,
    val kind: String,
    val quantity: Int,
    val physical: Int,
    val reserved: Int,
    val reason: String,
    val origin: UUID?,
)

data class PartMove(val id: UUID, val partId: UUID, val kind: PartMoveKind, val quantity: Int, val reason: String, val origin: UUID?)

private const val MOVE_CONFLICT = "Confira o saldo, a origem e os dados do movimento"

private fun pieces(count: Long) = if (count == 1L) "pedida" else "pedidas"

/**
 * Movimentos manuais de peças. Abertura uma única vez por peça; estorno exige a origem, devolve exatamente o seu efeito
 * e não pode ser estornado. O reservado nunca fica negativo e o livre nunca fica abaixo de zero.
 */
class PartLedger(private val events: List<PartEvent>) {
    /** Devolve o evento existente numa repetição idêntica, ou o novo evento a gravar. */
    fun move(move: PartMove, current: PartBalance): Pair<PartEvent, Boolean> {
        events.find { it.id == move.id }?.let {
            ensureNoConflict(
                it.kind == move.kind.name && it.quantity == move.quantity && it.reason == move.reason &&
                    it.origin == move.origin && it.partId == move.partId,
            ) { MOVE_CONFLICT }
            return it to false
        }
        val part = events.filter { it.partId == move.partId }
        ensure((move.kind == PartMoveKind.reversal) == (move.origin != null)) { "Informe a origem somente no estorno" }
        val (physical, reserved) = effect(move, part)
        val manual = part.sumOf { it.reserved.toLong() }
        ensureNoConflict(manual + reserved >= 0) {
            "Reserva manual insuficiente: $manual reservadas, ${-reserved} ${pieces(-reserved.toLong())}"
        }
        val taken = reserved - physical
        ensureNoConflict(current.free - taken >= 0) {
            "Saldo livre insuficiente: ${current.free} livres, $taken ${pieces(taken.toLong())}"
        }
        return PartEvent(move.id, move.partId, move.kind.name, move.quantity, physical, reserved, move.reason, move.origin) to true
    }

    private fun effect(move: PartMove, part: List<PartEvent>): Pair<Int, Int> = when (move.kind) {
        PartMoveKind.reversal -> {
            val source = part.find { it.id == move.origin } ?: conflict(MOVE_CONFLICT)
            ensureNoConflict(
                source.quantity == move.quantity && source.kind != PartMoveKind.reversal.name &&
                    part.none { it.origin == source.id },
            ) { MOVE_CONFLICT }
            -source.physical to -source.reserved
        }
        PartMoveKind.opening -> {
            ensureNoConflict(part.none { it.kind == PartMoveKind.opening.name }) {
                "O inventário inicial desta peça já foi registrado"
            }
            move.quantity to 0
        }
        else -> move.kind.physical * move.quantity to move.kind.reserved * move.quantity
    }
}

data class PartCapacity(
    val partId: UUID,
    val name: String,
    val perKit: Int,
    val ready: Long,
    val reserved: Long,
    val free: Long,
    val kits: Long,
)

data class Capacity(val kits: Long, val parts: List<PartCapacity>)

/** Linha do roteiro com a peça cadastrada e quantas unidades entram em um kit. */
data class KitPart(val partId: UUID, val name: String, val perKit: Int)

/** Kits montáveis com o saldo livre: o menor quociente entre as peças do roteiro limita a montagem. */
fun capacity(parts: List<KitPart>, balances: Map<UUID, PartBalance>): Capacity {
    val rows = parts.map { piece ->
        val balance = balances[piece.partId] ?: PartBalance()
        PartCapacity(piece.partId, piece.name, piece.perKit, balance.physical, balance.reserved, balance.free, balance.free / piece.perKit)
    }
    return Capacity(rows.minOf { it.kits }, rows)
}
