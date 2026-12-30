package erp.production.adapters.web

import erp.production.domain.Consumption
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.Quantity
import erp.shared.web.integerAtLeast
import erp.shared.web.listOrSingle
import erp.shared.web.materialItem
import erp.shared.web.nonZeroDecimal
import erp.shared.web.typedDecimal
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/** A recusa do consumo real fora do formato: negativo, texto ou número JSON. */
private const val REAL_FORMAT = "Informe o consumo real de cada material em até duas casas decimais"

/** A recusa do tempo informado fora do formato, texto ou fração; a faixa de 1 min a 99 h 59 é do domínio (`WorkedTime`). */
private const val TIME_FORMAT = "Informe quanto tempo levou em minutos inteiros"

/** Um item do consumo ou da perda, `{materialId, quantity}`, com a quantidade lida por [amount]. */
internal fun JsonNode.material(amount: JsonNode.() -> BigDecimal) = materialItem("Informe o material e a quantidade de cada consumo")
    .let { (id, quantity) -> Consumption(id, Quantity.of(quantity.amount())) }

data class ReportInput(
    val pieceIndex: JsonNode,
    val stepIndex: JsonNode,
    val quantity: JsonNode,
    /** A lista do consumo real; o objeto único da versão anterior é o ajuste com sinal sobre o previsto de um material. */
    val consumption: JsonNode? = null,
    val lost: JsonNode? = null,
    /** Peças além do lote, concluídas e perdidas, e o destino do excedente concluído (`next` ou `stock`). */
    val excess: JsonNode? = null,
    val excessLost: JsonNode? = null,
    val excessTo: String? = null,
    /** Quanto tempo levou, em minutos, para quem não iniciou a etapa; com início aberto, o relógio vale e ele é ignorado. */
    val minutes: JsonNode? = null,
)

/**
 * O apontamento lido do corpo: a lista do consumo real ou o ajuste da versão anterior, a perda e o excedente (zero sem valor), o
 * destino do excedente pela chave e o tempo informado (qualquer inteiro: a faixa é do domínio).
 */
fun ReportInput.command(): StageCommand {
    val (used, adjustment) = consumption.listOrSingle({ it.material { typedDecimal(REAL_FORMAT) } }, { it.material { consumed() } })
    return StageCommand(
        pieceIndex.integerAtLeast(0),
        stepIndex.integerAtLeast(0),
        quantity.integerAtLeast(0),
        used,
        lost.pieces(),
        adjustment,
        excess.pieces(),
        excessLost.pieces(),
        RoutingProgress.excessDestination(excessTo),
        minutes?.integerAtLeast(Int.MIN_VALUE, TIME_FORMAT, Int.MAX_VALUE),
    )
}

/** Peças opcionais do corpo: inteiro a partir de zero, zero sem valor. */
private fun JsonNode?.pieces() = this?.integerAtLeast(0) ?: 0

/** O ajuste do operador sobre a baixa automática: a perda é positiva, a sobra negativa (composição, 7.3). */
private fun JsonNode.consumed() = nonZeroDecimal("Informe o ajuste em até duas casas decimais", "Informe um ajuste diferente de zero")
