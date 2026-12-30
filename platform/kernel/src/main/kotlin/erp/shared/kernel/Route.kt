package erp.shared.kernel

import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Tipo do parâmetro de uma etapa: tempo em minutos, material consumido, informação em texto ou número (ex.: demãos). */
enum class ParameterKind(override val key: String) : Keyed {
    TIME("time"),
    MATERIAL("material"),
    INFO("info"),
    NUMBER("number"),
    ;

    override fun toString() = key
}

/**
 * Parâmetro de uma etapa; só os campos do seu [kind] vêm preenchidos. No tempo, [every] diz a cada quantas unidades da ficha
 * (peças, kits) os [minutes] valem: 120 min a cada 474 peças. Vazio, os minutos são de uma unidade só.
 */
data class StepParameter(
    val kind: ParameterKind,
    val name: String,
    val minutes: BigDecimal? = null,
    val materialId: UUID? = null,
    val unitId: UUID? = null,
    val quantity: BigDecimal? = null,
    val text: String? = null,
    val value: BigDecimal? = null,
    val every: Int? = null,
)

/** Parâmetro cadastrado no setor: o tipo e o nome, o campo que o cartão da etapa do setor mostra; o valor fica na etapa. */
data class SectorParameter(val kind: ParameterKind, val name: String)

/** Etapa do roteiro. O JSON antigo guardava só o nome; ver o desserializador no `ValueJson`. */
data class RouteStep(val name: String, val sectorId: String? = null, val parameters: List<StepParameter> = emptyList())

/**
 * O alvo de uma etapa, na ficha e na OS: a etapa [Piece.step] da peça [Piece.index], a etapa [Product.step] do roteiro do produto ou
 * o kit inteiro, que o terceiro monta por fora do roteiro. É como os contextos se falam; os índices de cada tabela ficam nela.
 */
sealed interface StepTarget {
    data class Piece(val index: Int, val step: Int) : StepTarget

    data class Product(val step: Int) : StepTarget

    data object WholeKit : StepTarget
}

/** Minutos do parâmetro por unidade da ficha: os do ciclo ÷ as unidades dele, com a precisão cheia; sem [StepParameter.every], os digitados. */
fun StepParameter.minutesEach(): BigDecimal {
    val typed = minutes ?: BigDecimal.ZERO
    return every?.let { typed.divide(it.toBigDecimal(), MathContext.DECIMAL128) } ?: typed
}

/** Soma dos parâmetros de tempo da etapa, por unidade da ficha. */
fun RouteStep.minutes(): BigDecimal = parameters.filter { it.kind == ParameterKind.TIME }.sumOf { it.minutesEach() }

/** Parâmetros de material da etapa. */
fun RouteStep.materials(): List<StepParameter> = parameters.filter { it.kind == ParameterKind.MATERIAL }
