package erp.costs.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.ensure
import erp.shared.kernel.isMoneyText
import java.math.BigDecimal

/**
 * R$/hora de cada etapa do roteiro, gravado pela fábrica e sugerido na próxima simulação de qualquer produto que use a etapa.
 * A chave é o nome da etapa, como na ficha publicada: a etapa não tem outra identidade. Renomeá-la numa versão nova da
 * ficha deixa a taxa antiga sem uso, e a simulação volta a pedir o R$/hora. A tela aceita só centavos (ADR 0008).
 */
object StageRates {
    const val NAME_MAX = 80
    const val MAX = 50

    fun validate(rates: Map<String, String>): Map<String, BigDecimal> {
        ensure(rates.size in 1..MAX) { "Informe de 1 a $MAX etapas" }
        return rates.entries.associate { (stage, rate) ->
            ensure(stage.isNotBlank() && stage.length <= NAME_MAX) { "Confira o nome da etapa" }
            ensure(isMoneyText(rate, Caps.UNIT_PRICE)) { "Informe o R$/hora de $stage com até duas casas decimais" }
            stage to rate.toBigDecimal().setScale(2)
        }
    }
}
