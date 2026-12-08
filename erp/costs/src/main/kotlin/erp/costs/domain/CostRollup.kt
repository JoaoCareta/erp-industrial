package erp.costs.domain

import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** O que deixa o custo indeterminado: o preço de uma matéria-prima ou o R$/hora de uma etapa. */
enum class CostGap(override val key: String) : Keyed {
    PRICE("price"),
    RATE("rate"),
    ;

    override fun toString() = key
}

/** Lacuna do custo: [name] é a matéria-prima sem preço ou a etapa sem R$/hora, como na ficha publicada. */
data class MissingCost(val gap: CostGap, val name: String)

/** Matéria-prima no custo por unidade; [unitCost] e [amount] são nulos quando ela não tem preço. */
data class InputCost(
    val materialId: UUID,
    val code: String,
    val name: String,
    val unitCode: String,
    val quantity: Quantity,
    val unitCost: Money?,
    val amount: Money?,
)

/** Etapa no custo por unidade: sem R$/hora, [rate] e [amount] ficam nulos, salvo na etapa sem minutos, que custa zero. */
data class StageLabor(val name: String, val minutes: Quantity, val rate: Money?, val amount: Money?)

/**
 * Custo por unidade de um item pela ficha publicada [version], ou pelo rascunho salvo, com [version] nula. Os totais ficam
 * nulos enquanto [missing] não estiver vazio.
 */
data class ItemCost(
    val itemId: UUID,
    val version: Int?,
    val method: PriceMethod,
    val inputs: List<InputCost>,
    val stages: List<StageLabor>,
    val materials: Money?,
    val labor: Money?,
    val total: Money?,
    val missing: List<MissingCost>,
)

/**
 * Custo calculado, nunca digitado (composição, decisão 6): as matérias-primas pelo preço em uso, no método da simulação, e a
 * mão de obra pelos minutos por unidade de cada etapa ao R$/hora dela. Soma com precisão cheia e arredonda só na saída
 * (ADR 0008). Preço ou R$/hora ausente deixa o custo indeterminado e entra em [ItemCost.missing], nunca vale zero.
 */
object CostRollup {
    fun method(text: String?): PriceMethod = ensureNotNull(keyed<PriceMethod>(text)) { "Confira o método de preço" }

    fun of(composition: ItemComposition, method: PriceMethod, prices: Map<UUID, UnitCost>, rates: Map<String, BigDecimal>): ItemCost {
        val raw = composition.inputs.map { prices[it.materialId]?.amount?.multiply(it.perUnit.value) }
        val inputs = composition.inputs.mapIndexed { index, line ->
            val unitCost = prices[line.materialId]?.let { Money.of(it.amount) }
            InputCost(line.materialId, line.code, line.name, line.unitCode, line.perUnit, unitCost, raw[index]?.let(Money::of))
        }
        val steps = composition.stageMinutes.entries.toList()
        val weighted = steps.map { (step, minutes) -> if (minutes.isZero) BigDecimal.ZERO else rates[step]?.multiply(minutes.value) }
        val stages = steps.mapIndexed { index, (step, minutes) ->
            StageLabor(step, minutes, rates[step]?.let(Money::of), weighted[index]?.perHour()?.let(Money::of))
        }
        val missing = composition.inputs.filterIndexed { index, _ -> raw[index] == null }.map { MissingCost(CostGap.PRICE, it.name) } +
            steps.filterIndexed { index, _ -> weighted[index] == null }.map { MissingCost(CostGap.RATE, it.key) }
        val materials = raw.total()
        val labor = weighted.total()?.perHour()
        val total = materials?.let { labor?.plus(it) }
        return ItemCost(
            composition.itemId,
            composition.version,
            method,
            inputs,
            stages,
            materials?.let(Money::of),
            labor?.let(Money::of),
            total?.let(Money::of),
            missing,
        )
    }

    /**
     * Preço por unidade de cada material da simulação do kit: o subproduto com ficha publicada ([calculated]) vale o custo
     * calculado dela, nunca o preço de Compras ([purchased], que traz o digitado antes da ficha); o custo calculado
     * indeterminado deixa o subproduto sem preço, nunca zero.
     */
    fun priced(purchased: Map<UUID, BigDecimal>, calculated: List<ItemCost>): Map<UUID, BigDecimal> =
        purchased - calculated.map { it.itemId }.toSet() + calculated.mapNotNull { cost -> cost.total?.let { cost.itemId to it.amount } }

    private fun List<BigDecimal?>.total(): BigDecimal? =
        if (any { it == null }) null else filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)

    /** Minutos vezes R$/hora, em reais. */
    private fun BigDecimal.perHour(): BigDecimal = divide(HOUR, MathContext.DECIMAL128)
}
