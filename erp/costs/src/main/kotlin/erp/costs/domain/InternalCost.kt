package erp.costs.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.dividedToCents
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.moneyText
import erp.shared.kernel.plain
import erp.shared.kernel.roundedToCents
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class InternalEstimate(val unitCost: String, val source: String)

data class ValuedUse(
    val orderId: UUID,
    /** O número da OS na unidade, que a tela mostra no lugar do identificador. */
    val orderNumber: Long,
    val reportId: UUID,
    val movementId: UUID,
    val quantity: String,
    val value: Money,
    val adjustment: Money,
)

data class InternalValuation(
    val estimatedUnitCost: Money?,
    val estimateSource: String?,
    val finalTotal: Money?,
    val finalUnitCost: Money?,
    val received: Int,
    val lost: Int,
    val provisionalValue: Money,
    val adjustment: Money,
    val remainingQuantity: String,
    val remainingValue: Money,
    val consumptions: List<ValuedUse>,
    val lossValue: Money,
    /** Sem estimativa, a da ficha do produto intermediário produzido, para preencher o campo (composição, 6.2). */
    val suggestion: EstimateSuggestion? = null,
)

/** O custo calculado da ficha do produto intermediário, em reais com 2 casas, e a origem que vai junto. */
data class EstimateSuggestion(val unitCost: Money, val source: String)

/** Uso de um lote interno por um apontamento de outra OS. */
data class LotUse(val orderId: UUID, val orderNumber: Long, val reportId: UUID, val movementId: UUID, val quantity: Quantity)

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

        fun estimate(input: InternalEstimate): Pair<BigDecimal, String> {
            val source = Text.clean(input.source)
            ensure(source.length in 1..Limits.NOTE) { "Informe a origem do custo provisório" }
            val unitCost = moneyText(input.unitCost, Caps.UNIT_PRICE) {
                "Informe um custo provisório em reais com até duas casas decimais, até ${Caps.text(Caps.UNIT_PRICE)}"
            }
            return unitCost.amount to source
        }

        /** Só a OS aberta e ainda sem estimativa recebe a sugestão. */
        fun wantsSuggestion(valuation: InternalValuation, closedAt: Instant?) = valuation.estimatedUnitCost == null && closedAt == null

        /** Composição, 6.2: o custo calculado com a precisão cheia só arredonda aqui, na exibição; sem custo, nada a sugerir. */
        fun suggestion(cost: CalculatedCost?): EstimateSuggestion? =
            cost?.total?.let { EstimateSuggestion(Money.of(it), "Ficha do produto intermediário V${cost.version}") }

        /**
         * Arredonda o valor acumulado de cada consumo a centavos e destina o restante ao saldo físico. O excedente do produto intermediário
         * aprovado na conferência conta em [received]: o mesmo total da OS por mais unidades boas baixa o custo por unidade.
         */
        fun value(basis: InternalCost?, received: Int, lost: Int, uses: List<LotUse>): InternalValuation {
            val quantity = received.toBigDecimal()
            val unit = basis?.estimate ?: BigDecimal.ZERO
            fun provisional(units: BigDecimal) = (units * unit).roundedToCents()
            val final = basis?.total?.amount
            fun cost(units: BigDecimal) = if (final == null ||
                received == 0
            ) {
                provisional(units)
            } else {
                (final * units).dividedToCents(quantity)
            }
            var issued = BigDecimal.ZERO
            val valued = uses.map { use ->
                val previous = issued
                issued += use.quantity.value
                val value = cost(issued) - cost(previous)
                val delta = value - (provisional(issued) - provisional(previous))
                ValuedUse(
                    use.orderId,
                    use.orderNumber,
                    use.reportId,
                    use.movementId,
                    use.quantity.toString(),
                    Money.of(value),
                    Money.of(delta),
                )
            }
            val provisionalValue = provisional(quantity)
            return InternalValuation(
                basis?.estimate?.let(Money::of), basis?.source, basis?.total,
                final?.takeIf {
                    received > 0
                }?.dividedToCents(quantity)?.let(Money::of),
                received, lost, Money.of(provisionalValue),
                Money.of((final ?: provisionalValue) - provisionalValue), (quantity - issued).plain(),
                Money.of(cost(quantity) - cost(issued)), valued,
                Money.of(if (received == 0) final ?: BigDecimal.ZERO else BigDecimal.ZERO),
            )
        }
    }
}
