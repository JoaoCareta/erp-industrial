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
        line.requireUnitOf(account)
        val free = ((account?.free ?: BigDecimal.ZERO) - (taken[line.materialId] ?: BigDecimal.ZERO)).max(BigDecimal.ZERO)
        val granted = quantity.min(free)
        if (granted < quantity) missing += line.missing(quantity - granted)
        taken.merge(line.materialId, granted, BigDecimal::add)
        line.takeIf { granted.signum() > 0 }?.copy(quantity = Quantity.of(granted))
    }
    ensureNoConflict(partial || missing.isEmpty()) { "Faltam ${missing.joinToString(" e ")} para reservar" }
    return reserved
}

/** A baixa de um material num apontamento (composição, 7.2): [quantity] sai da reserva da OS e, dela, [fromFree] vem do livre. */
data class ReportDebit(val materialId: UUID, val quantity: BigDecimal, val fromFree: BigDecimal)

/**
 * A baixa de um apontamento ([lines]) contra as contas travadas ([accounts]) e o que resta da reserva da OS ([left]). Cada
 * material sai primeiro da reserva e, no que passar dela (a OS liberada com falta, a perda), do saldo livre. Sem reserva nem
 * livre bastante, nada sai e a recusa diz o que falta de cada material (decisão 1 da composição).
 */
fun consumable(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>, left: Map<UUID, BigDecimal>): List<ReportDebit> {
    val missing = mutableListOf<String>()
    val debits = lines.sortedBy { it.materialId }.map { line ->
        val quantity = line.quantity.value
        requireLedgerQuantity(quantity)
        val account = accounts[line.materialId]
        line.requireUnitOf(account)
        val fromFree = (quantity - (left[line.materialId] ?: BigDecimal.ZERO)).max(BigDecimal.ZERO)
        val free = account?.free ?: BigDecimal.ZERO
        if (fromFree > free) missing += line.missing(fromFree - free)
        ReportDebit(line.materialId, quantity, fromFree)
    }
    ensureNoConflict(missing.isEmpty()) { "Faltam ${missing.joinToString(" e ")} para apontar" }
    return debits
}

/** A linha está na unidade da conta do material, quando ela existe. */
private fun ReservationLine.requireUnitOf(account: ReservableAccount?) =
    ensureNoConflict(account == null || unitId == account.unitId) { "A unidade de medida da ficha difere da unidade do estoque" }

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
