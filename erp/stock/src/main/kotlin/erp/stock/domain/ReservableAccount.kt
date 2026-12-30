package erp.stock.domain

import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.plain
import erp.stock.api.production.OrderDebit
import erp.stock.api.production.ReservationLine
import erp.stock.api.production.WaitingReservation
import java.math.BigDecimal
import java.util.UUID

/** A conta de um material, travada para a reserva: a unidade e o saldo livre (o físico menos o reservado). */
data class ReservableAccount(val unitId: UUID, val free: BigDecimal)

/**
 * As linhas da reserva de uma OS, na ordem dos materiais, conferidas contra as contas travadas ([accounts]: só os
 * materiais com conta na fábrica). Uma linha conta o que as anteriores do mesmo material já tomaram, como quando cada
 * uma gravava antes da conferência da seguinte. O material sem conta tem o livre zerado, e a recusa diz o que falta de cada
 * material (composição, 5.1); enquanto o livre de algum material estiver negativo (Economia), a recusa diz quais e quanto.
 * Com [partial] ("Liberar mesmo assim", 5.5a), nada é recusado por falta: cada linha toma o menor entre o pedido e o livre, e
 * a linha que não toma nada fica de fora.
 */
fun reservable(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>, partial: Boolean = false): List<ReservationLine> {
    if (!partial) refuseNegative(lines, accounts)
    val taken = mutableMapOf<UUID, BigDecimal>()
    val missing = mutableMapOf<UUID, BigDecimal>()
    val reserved = lines.sortedBy { it.materialId }.mapNotNull { line ->
        val quantity = line.quantity.value
        requireLedgerQuantity(quantity)
        val account = accounts[line.materialId]
        line.requireUnitOf(account)
        val free = ((account?.free ?: BigDecimal.ZERO) - (taken[line.materialId] ?: BigDecimal.ZERO)).max(BigDecimal.ZERO)
        val granted = quantity.min(free)
        if (granted < quantity) missing.merge(line.materialId, quantity - granted, BigDecimal::add)
        taken.merge(line.materialId, granted, BigDecimal::add)
        line.takeIf { granted.signum() > 0 }?.copy(quantity = Quantity.of(granted))
    }
    if (!partial) refuseMissing(lines, missing, "reservar")
    return reserved
}

/**
 * De onde sai a baixa de um material (Economia): [fromReserve] da reserva que resta da OS, [fromFree] do saldo livre (que entra
 * antes na reserva da OS, composição, 7.2) e [beyondFree] do que passa dos dois, que deixa o estoque negativo.
 */
data class ConsumptionDraw(val fromReserve: BigDecimal, val fromFree: BigDecimal, val beyondFree: BigDecimal) {
    /** O que a baixa tira da reserva da OS: o reservado e o livre que entrou nela. */
    val reserved: BigDecimal get() = fromReserve + fromFree

    companion object {
        fun of(quantity: BigDecimal, reservedLeft: BigDecimal, freeBefore: BigDecimal): ConsumptionDraw {
            val fromReserve = quantity.min(reservedLeft)
            val fromFree = (quantity - fromReserve).min(freeBefore.max(BigDecimal.ZERO))
            return ConsumptionDraw(fromReserve, fromFree, quantity - fromReserve - fromFree)
        }
    }
}

/** A baixa de um material num apontamento: [quantity] sai do físico, como [draw] reparte. */
data class ReportDebit(val materialId: UUID, val quantity: BigDecimal, val draw: ConsumptionDraw)

/**
 * O que as peças do estoque poupam a uma OS num material ao chegar depois da liberação (Decisão 9 do plano do estoque de
 * peças): [returned] sai do que resta da reserva dela e volta ao livre; [spared], o que passa desse resto (a falta da liberação
 * ou a baixa além da reserva), nunca foi reservado e entra reservado e devolvido ao mesmo tempo, como o que as peças poupam na
 * liberação. O total reservado continua contando o necessário inteiro, e a cobertura da falta (composição, 5.7) não volta a
 * pedir o que as peças já cobrem.
 */
data class PartSaving(val orderId: UUID, val materialId: UUID, val returned: BigDecimal, val spared: BigDecimal)

/**
 * O [PartSaving] de cada material das linhas de cada OS ([lines]: OS → linhas, somadas por material), contra o que resta da
 * reserva dela ([left]: OS → material → resto; o resto ausente ou negativo não devolve nada). Só os materiais com conta na
 * fábrica ([accounts]) têm o que lançar, e a linha sem economia fica de fora.
 */
fun partSavings(lines: Map<UUID, List<ReservationLine>>, left: Map<UUID, Map<UUID, BigDecimal>>, accounts: Set<UUID>): List<PartSaving> =
    lines.flatMap { (order, asked) ->
        asked.filter { it.materialId in accounts }.groupBy({ it.materialId }, { it.quantity.value }).mapNotNull { (material, amounts) ->
            val saved = amounts.fold(BigDecimal.ZERO, BigDecimal::add)
            val returned = saved.min((left[order]?.get(material) ?: BigDecimal.ZERO).max(BigDecimal.ZERO))
            PartSaving(order, material, returned, saved - returned).takeIf { saved.signum() > 0 }
        }
    }

/**
 * A baixa de um apontamento ([lines]) contra as contas travadas ([accounts]) e o que resta da reserva da OS ([left]). Nada é
 * recusado por falta de saldo: o que passar da reserva e do livre deixa o estoque negativo (Economia). Só o material sem conta
 * na fábrica é recusado, com o que falta de cada um, e nada sai.
 */
fun consumable(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>, left: Map<UUID, BigDecimal>): List<ReportDebit> {
    val missing = mutableMapOf<UUID, BigDecimal>()
    val debits = lines.sortedBy { it.materialId }.mapNotNull { line ->
        val quantity = line.quantity.value
        requireLedgerQuantity(quantity)
        val account = accounts[line.materialId]
        line.requireUnitOf(account)
        if (account == null) {
            missing.merge(line.materialId, quantity, BigDecimal::add)
            return@mapNotNull null
        }
        ReportDebit(line.materialId, quantity, ConsumptionDraw.of(quantity, left[line.materialId] ?: BigDecimal.ZERO, account.free))
    }
    refuseMissing(lines, missing, "apontar")
    return debits
}

/**
 * [consumable] de cada baixa de [debits] (uma por OS), na ordem, com o que resta da reserva de cada OS ([left]: OS → material →
 * resto): o livre que uma baixa toma (o que não sai da reserva) some para a seguinte, como se cada uma travasse as contas de novo.
 */
fun consumableInTurn(
    debits: List<OrderDebit>,
    accounts: Map<UUID, ReservableAccount>,
    left: Map<UUID, Map<UUID, BigDecimal>>,
): List<Pair<OrderDebit, List<ReportDebit>>> {
    val current = accounts.toMutableMap()
    return debits.map { debit ->
        val drawn = consumable(debit.lines, current, left[debit.orderId].orEmpty())
        for ((material, quantity, draw) in drawn) {
            current.computeIfPresent(material) { _, account -> account.copy(free = account.free - (quantity - draw.fromReserve)) }
        }
        debit to drawn
    }
}

/** A linha está na unidade da conta do material, quando ela existe. */
private fun ReservationLine.requireUnitOf(account: ReservableAccount?) =
    ensureNoConflict(account == null || unitId == account.unitId) { "A unidade de medida da ficha difere da unidade do estoque" }

/**
 * Recusa o que falta ([missing], por material) como a faixa "Faltam materiais" o lista: na ordem das [lines], uma vez por
 * material, "4 PL de Placa branca pintada" com vírgula decimal, separado por vírgula e o último por "e". O verbo vai no número:
 * "Falta 1 PL de Caixa" com um só material de 1, "Faltam" nos demais.
 */
private fun refuseMissing(lines: List<ReservationLine>, missing: Map<UUID, BigDecimal>, action: String) =
    ensureNoConflict(missing.isEmpty()) {
        val items = lines.distinctBy { it.materialId }.mapNotNull { line ->
            missing[line.materialId]?.let { "${it.plain().replace('.', ',')} ${line.unitCode} de ${line.name}" }
        }
        val verb = if (missing.values.singleOrNull()?.compareTo(BigDecimal.ONE) == 0) "Falta" else "Faltam"
        "$verb ${Text.series(items)} para $action"
    }

/** Recusa a reserva enquanto o livre de algum material das [lines] estiver negativo: "Placa (-3 PL), Lixa (-0,1 CX) e Cola (-3 G)". */
private fun refuseNegative(lines: List<ReservationLine>, accounts: Map<UUID, ReservableAccount>) {
    val negative = lines.distinctBy { it.materialId }.mapNotNull { line ->
        val free = accounts[line.materialId]?.free?.takeIf { it.signum() < 0 } ?: return@mapNotNull null
        "${line.name} (${free.plain().replace('.', ',')} ${line.unitCode})"
    }
    ensureNoConflict(negative.isEmpty()) { "Estoque negativo de ${Text.series(negative)}: dê entrada do material antes de reservar" }
}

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
