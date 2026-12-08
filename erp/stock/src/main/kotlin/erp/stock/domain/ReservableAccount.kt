package erp.stock.domain

import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.ReservationLine
import java.math.BigDecimal
import java.util.UUID

/** A conta de um material, travada para a reserva: a unidade e o saldo livre (o físico menos o reservado). */
data class ReservableAccount(val unitId: UUID, val free: BigDecimal)

/** Reserva, baixa e liberação de uma OS só acontecem em material com conta na fábrica. */
fun requireAccount(account: StockAccount?) = ensureNoConflict(account != null) { "Material sem saldo nesta fábrica" }

/** A baixa do reservado é condicional no banco: a gravação que não achou saldo reservado volta falsa. */
fun requireReservedConsumed(consumed: Boolean) = ensureNoConflict(consumed) { "Saldo reservado insuficiente para esta OS" }

/**
 * As linhas da reserva de uma OS, na ordem dos materiais, conferidas contra as contas travadas ([accounts]: só os
 * materiais com conta na fábrica). Uma linha conta o que as anteriores do mesmo material já tomaram, como quando cada
 * uma gravava antes da conferência da seguinte.
 */
fun reservable(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>): List<ReservationLine> {
    val taken = mutableMapOf<UUID, BigDecimal>()
    return lines.sortedBy { it.materialId }.onEach { (material, unit, line) ->
        val quantity = line.value
        requireLedgerQuantity(quantity)
        val account = accounts[material] ?: conflict("Material sem saldo nesta fábrica")
        ensureNoConflict(unit == account.unitId) { "A unidade de medida da ficha difere da unidade do estoque" }
        ensureNoConflict(quantity <= account.free - (taken[material] ?: BigDecimal.ZERO)) { "Saldo disponível insuficiente para a reserva" }
        taken.merge(material, quantity, BigDecimal::add)
    }
}
