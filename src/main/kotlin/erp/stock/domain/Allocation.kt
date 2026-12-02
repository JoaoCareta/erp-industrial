package erp.stock.domain

import erp.stock.api.Separation
import java.math.BigDecimal
import java.util.UUID

/**
 * Distribui a variação de uma conferência de kits entre as separações da OS. Um acréscimo ocupa as separações mais
 * antigas até `quantity`; uma redução devolve primeiro das mais recentes e nunca mais do que esta conferência ocupou.
 * Devolve a nova quantidade por separação alterada.
 */
fun allocateAssembly(separations: List<Separation>, assigned: Map<UUID, Int>, quantity: Int, changeInReceipt: Int): Map<UUID, Int> {
    val linked = assigned.values.sum()
    var delta = if (changeInReceipt < 0) maxOf(changeInReceipt, -linked) else minOf(changeInReceipt, quantity - linked)
    val ordered = if (delta < 0) separations.asReversed() else separations
    val changes = linkedMapOf<UUID, Int>()
    for (separation in ordered) {
        if (delta == 0) break
        val before = assigned[separation.id] ?: 0
        val change = delta.coerceIn(-before, separation.outstanding())
        if (change != 0) {
            changes[separation.id] = before + change
            delta -= change
        }
    }
    return changes
}

/** Saldo ainda não consumido de uma entrada interna. */
data class InternalLot(val movement: UUID, val remainder: BigDecimal)

/** Vincula um consumo às entradas internas na ordem física do extrato (primeiro a entrar, primeiro a sair). */
fun allocateLots(lots: List<InternalLot>, quantity: BigDecimal): List<Pair<UUID, BigDecimal>> {
    var pending = quantity
    val uses = mutableListOf<Pair<UUID, BigDecimal>>()
    for (lot in lots) {
        if (pending.signum() == 0) break
        val used = pending.min(lot.remainder)
        uses += lot.movement to used
        pending -= used
    }
    return uses
}
