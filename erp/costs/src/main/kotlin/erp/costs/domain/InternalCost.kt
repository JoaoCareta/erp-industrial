package erp.costs.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.isMoneyText
import erp.shared.kernel.money
import erp.shared.kernel.moneyText
import erp.shared.kernel.plain
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import java.time.Instant
import java.util.UUID

data class InternalEstimate(val unitCost: String, val source: String)

data class ValuedUse(
    val orderId: UUID,
    val reportId: UUID,
    val movementId: UUID,
    val quantity: String,
    val value: String,
    val adjustment: String,
)

data class InternalValuation(
    val estimatedUnitCost: String?,
    val estimateSource: String?,
    val finalTotal: String?,
    val finalUnitCost: String?,
    val received: Int,
    val lost: Int,
    val provisionalValue: String,
    val adjustment: String,
    val remainingQuantity: String,
    val remainingValue: String,
    val consumptions: List<ValuedUse>,
    val lossValue: String,
)

/** Uso de um lote interno por um apontamento de outra OS. */
data class LotUse(val orderId: UUID, val reportId: UUID, val movementId: UUID, val quantity: Quantity)

private fun BigDecimal.cents() = setScale(2, HALF_UP)

/**
 * Custo de uma OS de intermediário: estimativa unitária provisória até o encerramento, quando entra o custo total apurado.
 * O custo final se distribui somente pelas unidades aprovadas; perdas sem nenhuma unidade aprovada viram valor de perda.
 */
data class InternalCost(val estimate: BigDecimal, val source: String, val total: Money?) {
    fun hasEstimate(unitCost: BigDecimal, source: String) = unitCost.compareTo(estimate) == 0 && source == this.source

    /** Uma estimativa já registrada só aceita a repetição idêntica. */
    fun requireSameEstimate(unitCost: BigDecimal, source: String) =
        ensureNoConflict(hasEstimate(unitCost, source)) { "A OS já tem outra estimativa registrada" }

    /** Devolve falso quando o mesmo total já foi registrado. */
    fun finalizes(amount: Money, consumed: Boolean = false): Boolean {
        ensure(amount.amount.signum() > 0 || !consumed) { "O intermediário já foi consumido: informe o custo total apurado" }
        if (total == null) return true
        ensureNoConflict(amount == total) { "O encerramento já registrou outro custo total" }
        return false
    }

    companion object {
        /** A conferência da OS de intermediário exige a estimativa de custo e sua origem. */
        fun beforeReceipt(cost: InternalCost?) =
            ensureNoConflict(cost != null) { "Registre a estimativa de custo e sua origem antes da conferência" }

        fun beforeClosing(cost: InternalCost?): InternalCost = cost ?: conflict("Registre a estimativa antes de encerrar esta OS")

        fun beforeCorrection(cost: InternalCost?): InternalCost = cost ?: conflict("Registre a estimativa antes de corrigi-la")

        /** A estimativa nasce e é corrigida com a OS aberta. */
        fun requireOpen(closedAt: Instant?) = ensureNoConflict(closedAt == null) { "A OS está encerrada" }

        /** Custo total apurado em reais, com centavos. */
        fun total(text: String?): Money {
            val valid = ensureNotNull(text?.takeIf { isMoneyText(it, Caps.DOCUMENT) }) {
                "Informe o custo total apurado da OS em reais, até R$ 100 bilhões"
            }
            return Money.of(valid.toBigDecimal())
        }

        fun estimate(input: InternalEstimate): Pair<BigDecimal, String> {
            val source = Text.clean(input.source)
            ensure(source.length in 1..Limits.NOTE) { "Informe a origem do custo provisório" }
            val unitCost = moneyText(input.unitCost, Caps.UNIT_PRICE) {
                "Informe um custo provisório em reais com até duas casas decimais, até R$ 1 bilhão"
            }
            return unitCost.amount to source
        }

        /** Arredonda o valor acumulado de cada consumo a centavos e destina o restante ao saldo físico. */
        fun value(basis: InternalCost?, received: Int, lost: Int, uses: List<LotUse>): InternalValuation {
            val quantity = received.toBigDecimal()
            val unit = basis?.estimate ?: BigDecimal.ZERO
            fun provisional(units: BigDecimal) = (units * unit).cents()
            val final = basis?.total?.amount
            fun cost(units: BigDecimal) = if (final == null ||
                received == 0
            ) {
                provisional(units)
            } else {
                (final * units).divide(quantity, 2, HALF_UP)
            }
            var issued = BigDecimal.ZERO
            val valued = uses.map { use ->
                val previous = issued
                issued += use.quantity.value
                val value = cost(issued) - cost(previous)
                val delta = value - (provisional(issued) - provisional(previous))
                ValuedUse(use.orderId, use.reportId, use.movementId, use.quantity.toString(), value.toPlainString(), delta.toPlainString())
            }
            val provisionalValue = provisional(quantity)
            return InternalValuation(
                basis?.estimate?.money(), basis?.source, final?.toPlainString(),
                final?.takeIf {
                    received > 0
                }?.divide(quantity, 2, HALF_UP)?.toPlainString(),
                received, lost, provisionalValue.toPlainString(),
                ((final ?: provisionalValue) - provisionalValue).toPlainString(), (quantity - issued).plain(),
                (cost(quantity) - cost(issued)).toPlainString(), valued,
                (if (received == 0) final ?: BigDecimal.ZERO else BigDecimal.ZERO).cents().toPlainString(),
            )
        }
    }
}
