package erp.planning.domain

import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.PartBalance
import erp.stock.api.Separation
import java.util.UUID

/** A separação de peças livres para a montagem de uma OS. */
object AssemblyRules {
    /** Kits da OS ainda sem conferência nem separação ativa. */
    fun remaining(ordered: Int, received: Int, separations: List<Separation>) = ordered - received - separations.sumOf { it.outstanding() }

    /** A chave repetida devolve a separação gravada, desde que seja da mesma quantidade. */
    fun replayed(previous: Separation, kits: Int): Separation {
        ensureNoConflict(previous.quantity == kits) { "Chave já utilizada para outra quantidade" }
        return previous
    }

    /** Só a OS liberada e sem intermediário separa, e no máximo o que ainda falta separar dela. */
    fun requireSeparable(order: OrderView, received: Int, separations: List<Separation>, kits: Int) = ensureNoConflict(
        order.status == OrderStatus.RELEASED && order.output == null && kits <= remaining(order.quantity, received, separations),
    ) { "Confira o saldo a separar da OS" }

    /** Das peças que a OS guarda ([held]), as que seguem no estoque ([PartBalance.backed]). */
    fun backed(held: Map<UUID, Long>, balances: Map<UUID, PartBalance>): Map<UUID, Long> =
        held.mapValues { (part, quantity) -> balances[part]?.backed(quantity) ?: quantity }

    /**
     * As peças que a OS guarda ([held]) que a separação de [kits] tira dela, por peça do kit ([parts], as peças por kit):
     * a separação usa primeiro essas, depois as livres (R2-07).
     */
    fun fromHeld(kits: Int, parts: Map<UUID, Int>, held: Map<UUID, Long>): Map<UUID, Int> =
        parts.mapValues { (part, perKit) -> minOf(held[part] ?: 0, kits.toLong() * perKit).toInt() }.filterValues { it > 0 }

    /**
     * Cada peça do kit precisa, para os [kits], do saldo livre mais as que a própria OS guarda ([held]); a recusa
     * nomeia a primeira que falta e diz com qual OS, fora a que pede ([own], o número), as outras estão e o que fazer.
     */
    fun requireFree(
        kits: Int,
        parts: List<KitPart>,
        balances: Map<UUID, PartBalance>,
        held: Map<UUID, Long>,
        own: Long? = null,
    ) = parts.forEach { part ->
        val balance = balances[part.partId] ?: PartBalance()
        ensureNoConflict(balance.free + (held[part.partId] ?: 0) >= kits.toLong() * part.perKit) {
            "Saldo livre insuficiente para ${part.name}${balance.guidance(own)}"
        }
    }
}
