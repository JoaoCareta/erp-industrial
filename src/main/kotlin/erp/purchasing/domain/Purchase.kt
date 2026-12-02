package erp.purchasing.domain

import erp.purchasing.api.PriceMethod
import erp.shared.kernel.Limits
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.plain
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

private val AMOUNT = Regex("""\d{1,16}(\.\d{1,2})?""")

/** Compra de matéria-prima. A entrada no estoque é a movimentação `movementId`; o estorno usa a chave `reversalId`. */
data class Purchase(
    val id: UUID,
    val materialId: UUID,
    val unitId: UUID,
    val quantity: String,
    val amount: String,
    val date: LocalDate,
    val supplier: String,
    val movementId: UUID,
    val reversalId: UUID,
    val reversed: Boolean,
)

/** Pedido de registro de uma compra, já validado. */
data class PurchaseOrder(
    val id: UUID,
    val materialId: UUID,
    val unitId: UUID,
    val quantity: BigDecimal,
    val amount: BigDecimal,
    val date: LocalDate,
    val supplier: String,
) {
    /** A chave da compra só pode ser repetida com os mesmos dados. */
    fun requireSameAs(existing: Purchase) = ensureNoConflict(
        existing.materialId == materialId && existing.unitId == unitId && existing.quantity.toBigDecimal().compareTo(quantity) == 0 &&
            existing.supplier == supplier && existing.date == date && existing.amount == amount.toPlainString(),
    ) { "Chave de compra já utilizada" }

    companion object {
        fun of(
            id: UUID,
            material: UUID,
            unit: UUID,
            quantity: BigDecimal,
            amount: String,
            date: LocalDate,
            supplier: String,
        ): PurchaseOrder {
            val name = supplier.trim()
            ensure(name.length in 1..Limits.PARTY_NAME && AMOUNT.matches(amount)) { "Confira o fornecedor e o valor da compra" }
            return PurchaseOrder(id, material, unit, quantity, amount.toBigDecimal().setScale(2), date, name)
        }
    }
}

data class PurchaseSummary(val quantity: String, val amount: String?, val average: String?, val last: String?)

/** Compras efetivas (sem estorno) em ordem da mais recente para a mais antiga. */
object PurchaseMath {
    private fun price(amount: BigDecimal, quantity: BigDecimal) = amount.divide(quantity, 2, RoundingMode.HALF_UP).toPlainString()

    /** Quantidade e valor totais, preço médio ponderado e preço da compra mais recente; sem [prices], só a quantidade. */
    fun summary(rows: List<Purchase>, prices: Boolean = true): PurchaseSummary {
        val quantity = rows.sumOf { it.quantity.toBigDecimal() }
        if (!prices) return PurchaseSummary(quantity.plain(), null, null, null)
        val total = rows.sumOf { it.amount.toBigDecimal() }
        return PurchaseSummary(
            quantity.plain(),
            total.setScale(2).toPlainString(),
            if (rows.isEmpty()) null else price(total, quantity),
            rows.firstOrNull()?.let { price(it.amount.toBigDecimal(), it.quantity.toBigDecimal()) },
        )
    }

    /** Custo unitário por material, na unidade de referência, pela última compra ou pela média ponderada. */
    fun unitCosts(rows: List<Purchase>, method: PriceMethod): Map<UUID, BigDecimal> =
        rows.groupBy { it.materialId }.mapValues { (_, purchases) ->
            val first = purchases.first()
            when (method) {
                PriceMethod.last -> first.amount.toBigDecimal().divide(
                    first.quantity.toBigDecimal(),
                    Limits.UNIT_COST_SCALE,
                    RoundingMode.HALF_UP,
                )
                PriceMethod.average -> purchases.sumOf { it.amount.toBigDecimal() }
                    .divide(purchases.sumOf { it.quantity.toBigDecimal() }, Limits.UNIT_COST_SCALE, RoundingMode.HALF_UP)
            }
        }
}
