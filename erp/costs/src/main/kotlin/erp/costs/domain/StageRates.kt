package erp.costs.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.REAL_SYMBOL
import erp.shared.kernel.ensure
import erp.shared.kernel.isAboveCap
import erp.shared.kernel.moneyText
import java.math.BigDecimal

/**
 * R$/hora de cada etapa do roteiro, gravado pela fábrica e sugerido na próxima simulação de qualquer produto que use a etapa.
 * A chave é o nome da etapa, como na ficha publicada: a etapa não tem outra identidade. Renomeá-la numa versão nova da
 * ficha deixa a taxa antiga sem uso, e a simulação volta a pedir o R$/hora. A tela aceita só centavos (ADR 0008).
 */
object StageRates {
    const val STAGES_MAX = 50

    fun validate(rates: Map<String, String>): Map<String, BigDecimal> {
        ensure(rates.size in 1..STAGES_MAX) { "Informe de 1 a $STAGES_MAX etapas" }
        return rates.entries.associate { (stage, rate) ->
            ensure(stage.isNotBlank() && stage.length <= Limits.STEP_NAME) { "Confira o nome da etapa" }
            stage to moneyText(rate, Caps.UNIT_PRICE) { refusal(stage, rate) }.amount
        }
    }

    /** Acima do teto, a recusa diz o teto, como a tela; fora do formato, as casas decimais. */
    private fun refusal(stage: String, rate: String) = if (isAboveCap(rate, Caps.UNIT_PRICE)) {
        "Informe o $REAL_SYMBOL/hora de $stage de até ${Caps.amount(Caps.UNIT_PRICE)}"
    } else {
        "Informe o $REAL_SYMBOL/hora de $stage com até duas casas decimais"
    }

    /** O que o histórico de acessos registra: cada etapa alterada com a taxa (`Corte: 10.50`); a vírgula fica com a tela. */
    fun audited(changed: Map<String, BigDecimal>) = changed.entries.joinToString(" · ") { (stage, rate) ->
        "$stage: ${rate.toPlainString()}"
    }
}
