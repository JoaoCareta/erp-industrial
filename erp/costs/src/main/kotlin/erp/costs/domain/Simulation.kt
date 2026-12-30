package erp.costs.domain

import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Caps
import erp.shared.kernel.DecimalText
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.dividedToCents
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.isMoneyText
import erp.shared.kernel.keyed
import erp.shared.kernel.moneyText
import erp.shared.kernel.plain
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

data class StageRate(val name: String, val minutes: String? = null, val rate: String)

data class Estimate(
    val method: String,
    val stages: List<StageRate>,
    val external: String,
    val channel: String? = null,
    val commission: String? = null,
    val tax: String? = null,
    val margin: String? = null,
    val fixedFee: String = "0",
)

/** Linha de material da simulação; [calculated] marca o produto intermediário com ficha publicada, preçado pelo custo calculado dela. */
data class CostLine(
    val name: String,
    val quantity: String,
    val unit: String,
    val unitCost: Money?,
    val amount: Money?,
    val calculated: Boolean = false,
)

/** O [rate] devolve a taxa por hora como foi digitada; o [amount] é o custo da etapa, em reais. */
data class StageCost(val name: String, val minutes: String, val rate: String?, val amount: Money?)

data class Quote(
    val materials: List<CostLine>,
    val stages: List<StageCost>,
    val method: String,
    val external: Money?,
    val channel: String,
    val materialTotal: Money?,
    val labor: Money?,
    val direct: Money?,
    val price: Money?,
    /**
     * O material direto com preço em unidade diferente da ficha e, depois, o que falta ao custo calculado dos produtos
     * intermediários com ficha publicada: preço de matéria-prima ou R$/hora de etapa.
     */
    val missing: List<MissingCost> = emptyList(),
)

/** Material da ficha publicada, por kit, na unidade [unitId] da ficha; nula no produto do kit, que entra pelo custo calculado. */
data class RoutedMaterial(val materialId: UUID, val name: String, val unitId: UUID?, val unitCode: String, val perKit: Quantity)

private fun RoutedMaterial.pricedInAnotherUnit(prices: Map<UUID, UnitPrice>) = prices[materialId]?.let { it.unitId != unitId } == true

/** A unidade do produto do kit na simulação (ADR 0028): o produto acabado se conta por unidade. */
private const val PRODUCT_UNIT = "un"

/** Minutos numa hora: o R$/hora da etapa vale por minuto dividido por isto. */
internal val HOUR = 60.toBigDecimal()

/** Comissão, imposto e margem digitados, em percentual: até duas casas, como nos campos da tela (ADR 0016). */
private fun String.amount() = DecimalText.parse(this) { "Informe valores com até duas casas decimais" }

/** Valores em reais da simulação (R$/hora e serviço externo): até duas casas, como nos campos da tela. */
private fun String.reais() = moneyText(this, Caps.UNIT_PRICE) { "Informe valores em reais com até duas casas decimais" }.amount

object CostSimulation {
    /**
     * Os materiais e os minutos por kit da versão [kit], com a precisão cheia (composição, 4.4): os itens diretos e, de cada
     * peça pela ficha congelada ([ItemComposition.parts]), a quantidade por kit × o insumo e os minutos por peça, somados por
     * material, na mesma unidade, e por etapa. A OS reserva a quantidade com as seis casas do estoque; a simulação, não. No kit de produtos
     * (ADR 0028), cada produto vem antes, em unidades, para entrar pelo custo calculado dele.
     */
    fun routed(kit: ItemComposition): Pair<List<RoutedMaterial>, Map<String, Quantity>> {
        val parts = kit.parts.associateBy { it.itemId }
        val lines = kit.inputs.flatMap { line ->
            parts[line.materialId]?.inputs?.map { it to line.perUnit.value } ?: listOf(line to BigDecimal.ONE)
        }
        val materials = lines.groupBy { it.first.materialId to it.first.unitId }.values.map { group ->
            val (input) = group.first()
            val perKit = group.fold(BigDecimal.ZERO) { sum, (line, times) -> sum + line.perUnit.value * times }
            val unitCode = checkNotNull(input.unitCode) { "Material sem unidade" }
            RoutedMaterial(input.materialId, input.name, input.unitId, unitCode, Quantity.of(perKit))
        }
        val products = kit.products.map { RoutedMaterial(it.line.materialId, it.line.name, null, PRODUCT_UNIT, it.line.perUnit) }
        return products + materials to kit.kitMinutes()
    }

    /**
     * Preço de um kit: materiais pelo custo de compra, mão de obra pelos minutos publicados do roteiro e serviço externo.
     * Sem canal, a simulação é só industrial e não tem preço. Com canal, o preço divide o custo direto mais a taxa fixa pela fração
     * que resta depois de comissão, impostos e margem. Arredonda-se só na apresentação; um preço ausente, ou em unidade diferente da
     * ficha, deixa o preço do kit indeterminado.
     * Quem não vê custos recebe a simulação sem valores (as compras chegam vazias), e o preço só aparece com custos, preços e margem
     * visíveis, pois um preço sobre custos ocultos revelaria o custo com margem zero. O produto intermediário com ficha publicada
     * ([calculated]) vale o custo calculado dela, nunca o preço de Compras.
     */
    fun quote(
        materials: List<RoutedMaterial>,
        steps: List<String>,
        stageMinutes: Map<String, Quantity>,
        input: Estimate,
        prices: Map<UUID, UnitPrice>,
        visible: CostFields,
        calculated: List<CalculatedCost> = emptyList(),
    ): Quote {
        ensure(input.stages.map { it.name }.sorted() == steps.sorted()) { "Informe a taxa de cada etapa do roteiro" }
        ensureNotNull(keyed<PriceMethod>(input.method)) { "Confira o método de preço" }
        ensure(isMoneyText(input.fixedFee, Caps.UNIT_PRICE)) { "Taxa fixa inválida" }
        val fixedFee = input.fixedFee.toBigDecimal()
        val fraction = input.channel?.let { channel ->
            ensure(Text.clean(channel).length in 1..Limits.SALE_CHANNEL) { "Informe o canal de venda" }
            val deductions = listOf(input.commission, input.tax, input.margin).map {
                ensureNotNull(it) { "Informe o canal e suas condições comerciais" }.amount()
            }.fold(BigDecimal.ZERO, BigDecimal::add)
            (BigDecimal.ONE - deductions.movePointLeft(2)).also {
                ensure(it.signum() > 0) { "As deduções do canal devem ficar abaixo de ${BasisPoints.WHOLE_TEXT}" }
            }
        }
        ensure(fraction != null || (input.commission == null && input.tax == null && input.margin == null && fixedFee.signum() == 0)) {
            "Informe o canal e suas condições comerciais"
        }
        val external = input.external.reais()
        val costed = calculated.associate { it.itemId to it.total }
        val unitCosts = materials.map { line ->
            if (line.materialId in costed) costed[line.materialId] else prices[line.materialId]?.inUnit(line.unitId)?.amount
        }
        val raw = materials.zip(unitCosts) { line, cost -> cost?.multiply(line.perKit.value) }
        val otherUnit = materials.filter { it.materialId !in costed && it.pricedInAnotherUnit(prices) }
            .map { MissingCost(CostGap.UNIT, it.name) }
        val lines = materials.mapIndexed { index, line ->
            val unitCost = unitCosts[index]?.let(Money::of)
            val quantity = line.perKit.value.setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP).plain()
            CostLine(line.name, quantity, line.unitCode, unitCost, raw[index]?.let(Money::of), line.materialId in costed)
        }
        val weighted = input.stages.map { stageMinutes.getValue(it.name).value * it.rate.reais() }
        val stages = input.stages.mapIndexed { index, stage ->
            StageCost(
                stage.name,
                stageMinutes.getValue(stage.name).toString(),
                stage.rate.takeIf { visible.costs },
                Money.of(weighted[index].dividedToCents(HOUR)).takeIf { visible.costs },
            )
        }
        val labor = weighted.fold(BigDecimal.ZERO, BigDecimal::add).divide(HOUR, MathContext.DECIMAL128)
        val materialTotal = if (raw.any { it == null }) null else raw.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
        val direct = materialTotal?.plus(labor)?.plus(external)
        val price = fraction?.let { direct?.plus(fixedFee)?.dividedToCents(it) }?.let(Money::of)
        return Quote(
            lines, stages, input.method, Money.of(external).takeIf { visible.costs }, input.channel.orEmpty(),
            materialTotal?.let(Money::of)?.takeIf { visible.costs }, Money.of(labor).takeIf { visible.costs },
            direct?.let(Money::of)?.takeIf { visible.costs }, price?.takeIf { visible.costs && visible.prices && visible.margin },
            (otherUnit + calculated.flatMap { it.missing }).distinct(),
        )
    }
}
