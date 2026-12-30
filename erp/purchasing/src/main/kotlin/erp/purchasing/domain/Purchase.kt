package erp.purchasing.domain

import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Caps
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.UnitCost
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.moneyText
import erp.stock.api.PriceInUse
import erp.stock.api.PriceSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Período do resumo de compras de um material. */
object PurchasePeriod {
    /** Sem datas, vale o último ano até hoje; só com o início, um ano a partir dele, até hoje. Nunca passa de 1 ano. */
    fun summary(from: LocalDate?, until: LocalDate?, today: () -> LocalDate): Pair<LocalDate, LocalDate> {
        val end = until ?: from?.plusYears(1)?.coerceAtMost(today()) ?: today()
        val start = from ?: end.minusYears(1)
        BusinessDate.period(start, end)
        return start to end
    }
}

/** A situação de uma compra no filtro do histórico: a que vale ou a estornada ([Purchase.reversed]). */
enum class PurchaseState(override val key: String) : Keyed {
    VALID("valid"),
    REVERSED("reversed"),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<PurchaseState>(text)) { "Situação da compra inválida" }
    }
}

/** Compra de matéria-prima. A entrada no estoque é a movimentação `movementId`; o estorno usa a chave `reversalId`. */
data class Purchase(
    val id: UUID,
    val materialId: UUID,
    val unitId: UUID,
    val quantity: Quantity,
    val amount: Money,
    val date: LocalDate,
    val supplier: String,
    val movementId: UUID,
    val reversalId: UUID,
    val reversed: Boolean,
    /** Quem registrou, só no histórico e para quem vê os nomes. */
    val actorName: String? = null,
) {
    /** O preço por unidade desta compra: o valor total pela quantidade, arredondado aos centavos. */
    val unitPrice: Money get() = Money.of(amount.per(quantity))

    /**
     * O motivo do estorno no histórico de acessos: a quantidade com a unidade e o fornecedor (dia na fábrica, R1-10), e a data e
     * o valor da compra (Terceiro dia, T1-15), que a tela mostra em dd/mm/aaaa e em reais.
     */
    fun reversalReason(unitCode: String) = "$quantity $unitCode de $supplier, compra de $date: $amount"
}

/** Pedido de registro de uma compra, já validado. */
const val INTERMEDIATE_PRODUCT_PURCHASE =
    "Compras registra só matéria-prima: o produto intermediário entra no estoque pela OS de produto intermediário"

data class PurchaseOrder(
    val id: UUID,
    val materialId: UUID,
    val unitId: UUID,
    val quantity: Quantity,
    val amount: Money,
    val date: LocalDate,
    val supplier: String,
) {
    /** A chave da compra só pode ser repetida com os mesmos dados. */
    fun requireSameAs(existing: Purchase) = ensureNoConflict(
        existing.materialId == materialId && existing.unitId == unitId && existing.quantity == quantity &&
            existing.supplier == supplier && existing.date == date && existing.amount == amount,
    ) { "Chave de compra já utilizada" }

    /** Compras registra só matéria-prima: o produto intermediário (um dos [intermediateProducts] do grupo) entra no estoque pela OS de produto intermediário. */
    fun requireRaw(intermediateProducts: Set<UUID>) = ensure(materialId !in intermediateProducts) { INTERMEDIATE_PRODUCT_PURCHASE }

    companion object {
        /** A compra sem valor puxaria o custo médio para baixo: o valor total começa num centavo. */
        const val ZERO_AMOUNT = "Informe um valor total da compra maior que zero"

        fun of(
            id: UUID,
            material: UUID,
            unit: UUID,
            quantity: BigDecimal,
            amount: String,
            date: LocalDate,
            supplier: String,
        ): PurchaseOrder {
            val name = Text.clean(supplier)
            val refusal = { "Confira o fornecedor e o valor da compra (até ${Caps.text(Caps.DOCUMENT)})" }
            ensure(name.length in 1..Limits.NAME, refusal)
            val total = moneyText(amount, Caps.DOCUMENT, refusal)
            ensure(total > Money.ZERO) { ZERO_AMOUNT }
            return PurchaseOrder(id, material, unit, Quantity.of(quantity), total, date, name)
        }
    }
}

/** Resumo das compras de um material no período; [priceInUse] não depende do período (ver [PurchaseMath.inUse]). */
data class PurchaseSummary(val quantity: Quantity, val amount: Money?, val average: Money?, val last: Money?, val priceInUse: PriceInUse?)

/** As compras efetivas (sem estorno) de um material: a mais recente ([last]) e a quantidade e o valor de todas somados. */
data class Purchased(val last: Purchase, val quantity: Quantity, val amount: Money)

/** Compras efetivas (sem estorno) em ordem da mais recente para a mais antiga. */
object PurchaseMath {
    private fun List<Purchase>.quantity() = fold(Quantity.ZERO) { sum, row -> sum + row.quantity }

    private fun List<Purchase>.amount() = fold(Money.ZERO) { sum, row -> sum + row.amount }

    /**
     * Quantidade e valor totais, preço médio ponderado, preço da compra mais recente e o preço em uso ([inUse]); sem
     * [prices], só a quantidade, e o preço em uso nem é lido.
     */
    fun summary(rows: List<Purchase>, prices: Boolean = true, inUse: () -> PriceInUse? = { null }): PurchaseSummary {
        val quantity = rows.quantity()
        if (!prices) return PurchaseSummary(quantity, null, null, null, null)
        val total = rows.amount()
        return PurchaseSummary(
            quantity,
            total,
            if (rows.isEmpty()) null else Money.of(total.per(quantity)),
            rows.firstOrNull()?.unitPrice,
            inUse(),
        )
    }

    /**
     * Preço em uso de cada material, com a unidade em que ele está: a das compras ou, no digitado, a do material ([units]). Vale o
     * digitado ([typed]) quando é mais recente que a última compra ([MaterialPrice.prevailsOver]); senão o das compras ([rows]),
     * pela última ou pela média ponderada. Sem compra, vale o digitado; sem nenhum dos dois, o material fica fora do mapa.
     */
    fun unitCosts(
        rows: List<Purchased>,
        method: PriceMethod,
        typed: Map<UUID, MaterialPrice>,
        units: Map<UUID, UUID>,
        zone: ZoneId,
    ): Map<UUID, UnitPrice> {
        val bought = rows.associateBy { it.last.materialId }
        return (bought.keys + typed.keys).associateWith { material ->
            typed[material]?.takeIf { it.prevailsOver(bought[material]?.last, zone) }
                ?.let { UnitPrice(UnitCost.of(it.unitPrice.amount), units.getValue(material)) }
                ?: purchased(bought.getValue(material), method)
        }
    }

    /**
     * O preço em uso pela regra do mais recente contra a última compra ([last]): o digitado ([typed]), no dia em que foi
     * digitado, quando prevalece; senão o preço por unidade da última compra, em reais, na data dela e com o fornecedor dela.
     * Sem nenhum, nulo.
     */
    fun inUse(last: Purchase?, typed: MaterialPrice?, zone: ZoneId): PriceInUse? = when {
        typed != null && typed.prevailsOver(last, zone) -> PriceInUse(typed.unitPrice, PriceSource.TYPED, typed.date(zone))
        last != null -> PriceInUse(last.unitPrice, PriceSource.PURCHASE, last.date, last.supplier)
        else -> null
    }

    /** Custo unitário das compras de um material, pela última ou pela média ponderada, na unidade delas: a da conta da fábrica. */
    private fun purchased(bought: Purchased, method: PriceMethod): UnitPrice {
        val last = bought.last
        val (amount, quantity) = if (method == PriceMethod.LAST) last.amount to last.quantity else bought.amount to bought.quantity
        return UnitPrice(UnitCost.of(amount.per(quantity, Limits.UNIT_COST_SCALE)), last.unitId)
    }
}
