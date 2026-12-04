package erp.costs.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import java.math.BigDecimal
import java.util.UUID

/**
 * R$/hora de cada etapa do roteiro, gravado pela fábrica e sugerido na próxima simulação de qualquer produto que use a etapa.
 * A chave é o nome da etapa, como na ficha publicada. A tela aceita só centavos, então o valor gravado tem duas casas.
 */
object StageRates {
    const val NAME_MAX = 80
    const val MAX = 50
    private val RATE = Regex("""\d{1,13}(\.\d{1,2})?""")

    fun validate(rates: Map<String, String>): Map<String, BigDecimal> {
        ensure(rates.size in 1..MAX) { "Informe de 1 a $MAX etapas" }
        return rates.entries.associate { (stage, rate) ->
            ensure(stage.isNotBlank() && stage.length <= NAME_MAX) { "Confira o nome da etapa" }
            ensure(RATE.matches(rate)) { "Informe o R$/hora de $stage com até duas casas decimais" }
            stage to rate.toBigDecimal().setScale(2)
        }
    }
}

/**
 * Preço de cada material digitado na simulação, por unidade de referência, gravado pela fábrica. Independe das compras:
 * a simulação usa o preço digitado e só recorre ao custo de compra do material sem preço.
 */
object MaterialPrices {
    const val MAX = 200
    private val PRICE = Regex("""\d{1,13}(\.\d{1,2})?""")

    /** Mapa vazio é válido na simulação (só compras); gravar exige ao menos um preço. */
    fun validate(prices: Map<String, String>): Map<UUID, BigDecimal> {
        ensure(prices.size <= MAX) { "Informe no máximo $MAX materiais" }
        return prices.entries.associate { (material, price) ->
            val id = ensureNotNull(runCatching { UUID.fromString(material) }.getOrNull()) { "Confira o material" }
            ensure(PRICE.matches(price)) { "Informe o preço do material com até duas casas decimais" }
            id to price.toBigDecimal().setScale(2)
        }
    }
}
