package erp.costs.domain

import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

/**
 * O que deixa o custo indeterminado: o preço de uma matéria-prima, ausente ou em unidade diferente da ficha, o R$/hora de uma
 * etapa ou a ficha publicada de um produto do kit (ADR 0028).
 */
enum class CostGap(override val key: String) : Keyed {
    PRICE("price"),
    UNIT("unit"),
    RATE("rate"),
    SHEET("sheet"),
    ;

    override fun toString() = key
}

/** Lacuna do custo: [name] é a matéria-prima sem preço na unidade da ficha, a etapa sem R$/hora ou o produto sem ficha, como na ficha publicada. */
data class MissingCost(val gap: CostGap, val name: String)

/**
 * Insumo, matéria-prima ou produto intermediário, no custo por unidade; [unitCost] e [amount] são nulos quando ele não tem preço. No
 * kit, a peça também é uma linha, sem unidade ([unitCode] nulo), pelos materiais da ficha dela; os minutos dela vão para as
 * etapas do kit. No kit de produtos, cada produto é uma linha sem unidade, antes das demais, pelo custo calculado dele.
 */
data class InputCost(
    val materialId: UUID,
    val code: String,
    val name: String,
    val unitCode: String?,
    val quantity: Quantity,
    val unitCost: Money?,
    val amount: Money?,
)

/** Etapa no custo por unidade: sem R$/hora, [rate] e [amount] ficam nulos, salvo na etapa sem minutos, que custa zero. */
data class StageLabor(val name: String, val minutes: Quantity, val rate: Money?, val amount: Money?)

/**
 * Custo por unidade de um item pela ficha publicada [version], ou pelo rascunho salvo, com [version] nula. Os totais ficam
 * nulos enquanto [missing] não estiver vazio. [products] soma os produtos do kit (ADR 0028): zero na ficha que não é de kit.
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
    val products: Money?,
)

/**
 * Custo calculado de um produto intermediário para a conta do nível de cima (o produto intermediário ou a peça que o leva, ou o kit): o [total]
 * com a precisão cheia, nulo quando indeterminado, e o que falta para calculá-lo ([missing]). Só a saída arredonda (ADR 0008).
 */
data class CalculatedCost(val itemId: UUID, val total: BigDecimal?, val missing: List<MissingCost>, val version: Int? = null)

/**
 * Custo calculado, nunca digitado (composição, decisão 6): as matérias-primas pelo preço em uso, no método da simulação, e a
 * mão de obra pelos minutos por unidade de cada etapa ao R$/hora dela. Soma com precisão cheia e arredonda só na saída
 * (ADR 0008). Preço ou R$/hora ausente, ou preço em unidade diferente da ficha, deixa o custo indeterminado e entra em
 * [ItemCost.missing], nunca vale zero.
 */
object CostRollup {
    fun method(text: String?): PriceMethod = ensureNotNull(keyed<PriceMethod>(text)) { "Confira o método de preço" }

    /**
     * O custo de [composition]. A peça sobe um nível (composição, 3.3): o produto intermediário com ficha publicada entre os insumos
     * ([calculated]) entra pelo custo calculado dela, com a precisão cheia, e, indeterminado, deixa na peça o que falta nele. O
     * kit sobe o último (4.4): cada peça, pela ficha congelada na versão ([ItemComposition.parts]), entra nos materiais pelos
     * materiais dela, e os minutos dela, vezes a quantidade por kit, nas etapas do kit, porque a peça é cortada na OS do kit
     * (correção 1 da Fase 4A). Os subtotais batem com a simulação da mesma versão.
     */
    fun of(
        composition: ItemComposition,
        method: PriceMethod,
        prices: Map<UUID, UnitPrice>,
        rates: Map<String, BigDecimal>,
        calculated: List<CalculatedCost> = emptyList(),
    ): ItemCost {
        val sums = Sums(composition, prices, rates, calculated)
        val inputs = (composition.products.map { it.line } + composition.inputs).mapIndexed { index, line ->
            val unitCost = sums.unit[line.materialId]?.let(Money::of)
            InputCost(
                line.materialId,
                line.code,
                line.name,
                line.unitCode,
                line.perUnit.shown(),
                unitCost,
                sums.lines[index]?.let(Money::of),
            )
        }
        val stages = sums.steps.mapIndexed { index, (step, minutes) ->
            StageLabor(step, minutes.shown(), rates[step]?.let(Money::of), sums.weighted[index]?.perHour()?.let(Money::of))
        }
        return ItemCost(
            composition.itemId,
            composition.version,
            method,
            inputs,
            stages,
            sums.materials?.let(Money::of),
            sums.labor?.let(Money::of),
            sums.total?.let(Money::of),
            sums.missing,
            sums.products?.let(Money::of),
        )
    }

    /**
     * O custo calculado de cada produto do kit [composition] (ADR 0028), pela última ficha publicada dele, sobre os produtos intermediários
     * ([calculated]), com a precisão cheia; o produto sem ficha fica indeterminado, com a lacuna da ficha.
     */
    fun products(
        composition: ItemComposition,
        prices: Map<UUID, UnitPrice>,
        rates: Map<String, BigDecimal>,
        calculated: List<CalculatedCost> = emptyList(),
    ): List<CalculatedCost> = composition.products.map { product ->
        product.sheet?.let { calculated(it, prices, rates, calculated) }
            ?: CalculatedCost(product.line.materialId, null, listOf(MissingCost(CostGap.SHEET, product.line.name)))
    }

    /**
     * O custo calculado de cada uma das [intermediateProducts], as fichas de produto intermediário que a conta alcança, de baixo para cima: o que leva
     * outro soma o custo calculado dele (ADR 0027). O que não está entre elas, sem ficha publicada, vale o preço em uso. A
     * publicação garante que uma ficha não leva, em nível nenhum, o que ela produz (`Composition.requireAcyclic`).
     */
    fun calculated(
        intermediateProducts: Collection<ItemComposition>,
        prices: Map<UUID, UnitPrice>,
        rates: Map<String, BigDecimal>,
    ): List<CalculatedCost> {
        val sheets = intermediateProducts.associateBy { it.itemId }
        val done = LinkedHashMap<UUID, CalculatedCost>()
        fun cost(sheet: ItemComposition): CalculatedCost = done.getOrPut(sheet.itemId) {
            calculated(sheet, prices, rates, sheet.inputs.mapNotNull { sheets[it.materialId] }.map(::cost))
        }
        return intermediateProducts.map(::cost)
    }

    /**
     * O custo calculado de [composition] (um produto intermediário, ou a peça sobre os produtos intermediários dela, em [nested]) para o nível de cima,
     * sem arredondar.
     */
    fun calculated(
        composition: ItemComposition,
        prices: Map<UUID, UnitPrice>,
        rates: Map<String, BigDecimal>,
        nested: List<CalculatedCost> = emptyList(),
    ): CalculatedCost {
        val sums = Sums(composition, prices, rates, nested)
        return CalculatedCost(composition.itemId, sums.total, sums.missing, composition.version)
    }

    /**
     * Preço por unidade de cada material: o produto intermediário com ficha publicada ([calculated]) vale o custo
     * calculado dela, com a precisão cheia, nunca o preço de Compras ([purchased], que traz o digitado antes da ficha); o custo
     * calculado indeterminado deixa o produto intermediário sem preço, nunca zero.
     */
    fun priced(purchased: Map<UUID, BigDecimal>, calculated: List<CalculatedCost>): Map<UUID, BigDecimal> =
        purchased - calculated.map { it.itemId }.toSet() + calculated.mapNotNull { cost -> cost.total?.let { cost.itemId to it } }

    /** O que falta ao [material] que ficou sem valor: um preço, ou o preço [prices] tem, mas em unidade diferente da ficha. */
    private fun unpriced(material: UUID, name: String, prices: Map<UUID, UnitPrice>) =
        MissingCost(if (material in prices) CostGap.UNIT else CostGap.PRICE, name)

    /**
     * As contas de [composition] com a precisão cheia: cada linha, cada etapa, os subtotais, o total e o que falta. No kit, cada
     * peça ([parts]) é somada pela ficha dela, sobre os mesmos produtos intermediários, e vale na linha só pelos materiais.
     */
    private class Sums(
        composition: ItemComposition,
        prices: Map<UUID, UnitPrice>,
        rates: Map<String, BigDecimal>,
        calculated: List<CalculatedCost>,
    ) {
        private val parts: Map<UUID, Sums> = composition.parts.associate { it.itemId to Sums(it, prices, rates, calculated) }
        private val bundled: List<CalculatedCost> = products(composition, prices, rates, calculated)
        private val purchased = composition.inputs.mapNotNull { line ->
            prices[line.materialId]?.inUnit(line.unitId)?.let { line.materialId to it.amount }
        }.toMap()
        val unit: Map<UUID, BigDecimal> = priced(purchased, calculated) +
            parts.mapNotNull { (part, sums) -> sums.materials?.let { part to it } } +
            bundled.mapNotNull { cost -> cost.total?.let { cost.itemId to it } }
        private val all = composition.products.map { it.line } + composition.inputs

        /** O valor de cada linha: os produtos do kit, depois os insumos. */
        val lines: List<BigDecimal?> = all.map { unit[it.materialId]?.multiply(it.perUnit.value) }
        val steps = composition.kitMinutes().entries.toList()
        val weighted = steps.map { (step, minutes) -> if (minutes.isZero) BigDecimal.ZERO else rates[step]?.multiply(minutes.value) }
        val products: BigDecimal? = lines.take(composition.products.size).summed()
        val materials: BigDecimal? = lines.drop(composition.products.size).summed()
        val labor: BigDecimal? = weighted.summed()?.perHour()
        val total: BigDecimal? = listOf(products, materials, labor).summed()
        val missing: List<MissingCost> = run {
            val nested = calculated.associate { it.itemId to it.missing } + parts.mapValues { it.value.missing } +
                bundled.associate { it.itemId to it.missing }
            val open = all.filterIndexed { index, _ -> lines[index] == null }
            val gaps = open.flatMap { nested[it.materialId] ?: listOf(unpriced(it.materialId, it.name, prices)) } +
                steps.filterIndexed { index, _ -> weighted[index] == null }.map { MissingCost(CostGap.RATE, it.key) }
            gaps.distinct()
        }
    }

    private fun List<BigDecimal?>.summed(): BigDecimal? =
        if (any { it == null }) null else filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)

    /** Minutos vezes R$/hora, em reais. */
    private fun BigDecimal.perHour(): BigDecimal = divide(HOUR, MathContext.DECIMAL128)

    /** A quantidade e os minutos aparecem com as seis casas do estoque; a fração da placa (1/33) segue cheia na conta. */
    private fun Quantity.shown(): Quantity = Quantity.of(value.setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP))
}

/**
 * Os minutos por unidade da composição: os dela e, no kit, os de cada peça pela ficha congelada vezes a quantidade por kit,
 * somados por etapa, com a precisão cheia. O custo do item e a simulação do kit somam por aqui.
 */
internal fun ItemComposition.kitMinutes(): Map<String, Quantity> {
    val byPart = parts.associateBy { it.itemId }
    val minutes = stageMinutes.mapValues { it.value.value }.toMutableMap()
    inputs.forEach { line ->
        byPart[line.materialId]?.stageMinutes?.forEach { (step, time) ->
            minutes.merge(step, time.value * line.perUnit.value, BigDecimal::add)
        }
    }
    return minutes.mapValues { Quantity.of(it.value) }
}
