package erp.costs.domain

import erp.shared.kernel.DecimalText
import erp.shared.kernel.ensure
import erp.shared.kernel.money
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
    val channel: String,
    val commission: String,
    val tax: String,
    val margin: String,
)

data class CostLine(val name: String, val quantity: String, val unit: String, val unitCost: String?, val amount: String?)

data class StageCost(val name: String, val minutes: String, val rate: String, val amount: String)

data class Quote(
    val materials: List<CostLine>,
    val stages: List<StageCost>,
    val method: String,
    val external: String,
    val channel: String,
    val materialTotal: String?,
    val labor: String,
    val direct: String?,
    val price: String?,
)

/** Material da ficha publicada, por kit, na unidade de referência. */
data class RoutedMaterial(val materialId: UUID, val name: String, val unitCode: String, val perKit: BigDecimal)

private val HOUR = 60.toBigDecimal()

private fun String.amount() = DecimalText.parse(this) { "Informe valores com até seis casas decimais" }

/**
 * Preço de um kit: materiais pelo custo de compra, mão de obra pelos minutos publicados do roteiro e serviço externo.
 * O preço divide o custo direto pela fração que resta depois de comissão, impostos e margem. Arredonda-se só na apresentação;
 * uma compra ausente deixa o preço indeterminado.
 */
object CostSimulation {
    fun quote(
        materials: List<RoutedMaterial>,
        steps: List<String>,
        stageMinutes: Map<String, BigDecimal>,
        input: Estimate,
        prices: Map<UUID, BigDecimal>,
    ): Quote {
        ensure(input.stages.map { it.name }.sorted() == steps.sorted()) { "Informe a taxa de cada etapa do roteiro" }
        ensure(input.method in setOf("last", "average") && input.channel.trim().length in 1..120) { "Confira o método de preço e o canal" }
        val fraction = BigDecimal.ONE - (input.commission.amount() + input.tax.amount() + input.margin.amount()).movePointLeft(2)
        ensure(fraction.signum() > 0) { "As deduções do canal devem ficar abaixo de 100%" }
        val external = input.external.amount()
        val raw = materials.map { prices[it.materialId]?.multiply(it.perKit) }
        val lines = materials.mapIndexed { index, line ->
            CostLine(line.name, line.perKit.toPlainString(), line.unitCode, prices[line.materialId]?.plain(), raw[index]?.money())
        }
        val weighted = input.stages.map { stageMinutes.getValue(it.name) * it.rate.amount() }
        val stages = input.stages.mapIndexed { index, stage ->
            StageCost(
                stage.name,
                stageMinutes.getValue(stage.name).plain(),
                stage.rate,
                weighted[index].divide(HOUR, 2, RoundingMode.HALF_UP).money(),
            )
        }
        val labor = weighted.fold(BigDecimal.ZERO, BigDecimal::add).divide(HOUR, MathContext.DECIMAL128)
        val materialTotal = if (raw.any { it == null }) null else raw.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
        val direct = materialTotal?.plus(labor)?.plus(external)
        return Quote(
            lines, stages, input.method, external.money(), input.channel, materialTotal?.money(), labor.money(), direct?.money(),
            direct?.divide(fraction, 2, RoundingMode.HALF_UP)?.money(),
        )
    }
}
