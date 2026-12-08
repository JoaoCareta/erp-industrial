package erp.stock.domain

import erp.shared.kernel.Quantity
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.plain
import erp.stock.api.ReservationLine
import erp.stock.api.WaitingReservation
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
 * uma gravava antes da conferência da seguinte. O material sem conta tem o livre zerado, e a recusa diz o que falta de cada
 * material (composição, 5.1). Com [partial] ("Liberar mesmo assim", 5.5a), nada é recusado por falta: cada linha toma o
 * menor entre o pedido e o livre, e a linha que não toma nada fica de fora.
 */
fun reservable(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>, partial: Boolean = false): List<ReservationLine> {
    val taken = mutableMapOf<UUID, BigDecimal>()
    val missing = mutableListOf<String>()
    val reserved = lines.sortedBy { it.materialId }.mapNotNull { line ->
        val quantity = line.quantity.value
        requireLedgerQuantity(quantity)
        val account = accounts[line.materialId]
        ensureNoConflict(account == null || line.unitId == account.unitId) { "A unidade de medida da ficha difere da unidade do estoque" }
        val free = ((account?.free ?: BigDecimal.ZERO) - (taken[line.materialId] ?: BigDecimal.ZERO)).max(BigDecimal.ZERO)
        val granted = quantity.min(free)
        if (granted < quantity) missing += line.missing(quantity - granted)
        taken.merge(line.materialId, granted, BigDecimal::add)
        line.takeIf { granted.signum() > 0 }?.copy(quantity = Quantity.of(granted))
    }
    ensureNoConflict(partial || missing.isEmpty()) { "Faltam ${missing.joinToString(" e ")} para reservar" }
    return reserved
}

/** O que falta da linha, como a recusa o escreve: "4 PL de Placa branca pintada", com vírgula decimal. */
private fun ReservationLine.missing(quantity: BigDecimal) = "${quantity.plain().replace('.', ',')} $unitCode de $name"

/** O que uma entrada de saldo livre acrescenta à reserva da OS [orderId] no material [materialId] (composição, 5.7). */
data class ShortageCover(val materialId: UUID, val orderId: UUID, val quantity: BigDecimal)

/**
 * Composição, 5.7: o livre das contas travadas ([accounts]) cobre a falta das OS liberadas com falta ([waiting], na ordem de
 * liberação), a mais antiga primeiro. Cada OS toma até o necessário menos o que já reservou ([reserved], por OS e material), e
 * nunca além do livre. A OS com outra unidade que a da conta, ou de material sem conta, continua esperando.
 */
fun coverShortages(
    waiting: List<WaitingReservation>,
    accounts: Map<UUID, ReservableAccount>,
    reserved: Map<UUID, Map<UUID, BigDecimal>>,
): List<ShortageCover> {
    val left = accounts.mapValues { (_, account) -> account.free }.toMutableMap()
    return waiting.mapNotNull { wait ->
        if (accounts[wait.materialId]?.unitId != wait.unitId) return@mapNotNull null
        val already = reserved[wait.orderId]?.get(wait.materialId) ?: BigDecimal.ZERO
        val granted = (wait.required.value - already).min(left.getValue(wait.materialId))
        if (granted.signum() <= 0) return@mapNotNull null
        left[wait.materialId] = left.getValue(wait.materialId) - granted
        ShortageCover(wait.materialId, wait.orderId, granted)
    }
}
