package erp.costs.domain

import erp.purchasing.api.PriceMethod
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Caps
import erp.shared.kernel.DecimalText
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Text
import erp.shared.kernel.UnitCost
import erp.shared.kernel.dividedToCents
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.isMoneyText
import erp.shared.kernel.keyed
import erp.shared.kernel.moneyText
import java.math.BigDecimal
import java.math.MathContext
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

data class CostLine(val name: String, val quantity: String, val unit: String, val unitCost: Money?, val amount: Money?)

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
)

/** Material da ficha publicada, por kit, na unidade de referência. */
data class RoutedMaterial(val materialId: UUID, val name: String, val unitCode: String, val perKit: Quantity)

private val HOUR = 60.toBigDecimal()

private fun String.amount() = DecimalText.parse(this) { "Informe valores com até seis casas decimais" }

/** Valores em reais da simulação (R$/hora e serviço externo): até duas casas, como nos campos da tela. */
private fun String.reais() = moneyText(this, Caps.UNIT_PRICE) { "Informe valores em reais com até duas casas decimais" }.amount

object CostSimulation {
    /**
     * Preço de cada material: o das compras, pelo método escolhido; sem compra, o custo do inventário inicial informado no
     * Estoque. Sem nenhum dos dois o material fica fora do mapa, sem preço, nunca a zero.
     */
    fun prices(purchased: Map<UUID, UnitCost>, opening: Map<UUID, UnitCost>) = (opening + purchased).mapValues { it.value.amount }

    /**
     * Preço de um kit: materiais pelo custo de compra, mão de obra pelos minutos publicados do roteiro e serviço externo.
     * Sem canal, a simulação é só industrial e não tem preço. Com canal, o preço divide o custo direto mais a taxa fixa pela fração
     * que resta depois de comissão, impostos e margem. Arredonda-se só na apresentação; uma compra ausente deixa o preço indeterminado.
     * Quem não vê custos recebe a simulação sem valores (as compras chegam vazias), e o preço só aparece com custos, preços e margem
     * visíveis, pois um preço sobre custos ocultos revelaria o custo com margem zero.
     */
    fun quote(
        materials: List<RoutedMaterial>,
        steps: List<String>,
        stageMinutes: Map<String, Quantity>,
        input: Estimate,
        prices: Map<UUID, BigDecimal>,
        visible: CostFields,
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
        val raw = materials.map { prices[it.materialId]?.multiply(it.perKit.value) }
        val lines = materials.mapIndexed { index, line ->
            val unitCost = prices[line.materialId]?.let(Money::of)
            CostLine(line.name, line.perKit.value.toPlainString(), line.unitCode, unitCost, raw[index]?.let(Money::of))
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
        )
    }
}
