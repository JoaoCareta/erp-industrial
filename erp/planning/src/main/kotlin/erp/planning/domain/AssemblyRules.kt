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

    /**
     * O estorno de um apontamento tira das concluídas as [parts] (peça → quantidade): o livre de cada uma precisa cobrir o que
     * sai, ou as peças já foram separadas ou montadas adiante.
     */
    fun requireReversible(parts: Map<UUID, Long>, balances: Map<UUID, PartBalance>) = parts.forEach { (part, quantity) ->
        ensureNoConflict((balances[part]?.free ?: 0) >= quantity) { "As peças deste apontamento já seguiram no roteiro" }
    }

    /** Cada peça do kit precisa de saldo livre para os [kits]; a recusa nomeia a primeira que falta. */
    fun requireFree(kits: Int, parts: List<KitPart>, balances: Map<UUID, PartBalance>) = parts.forEach { part ->
        ensureNoConflict((balances[part.partId]?.free ?: 0) >= kits.toLong() * part.perKit) { "Saldo livre insuficiente para ${part.name}" }
    }
}
