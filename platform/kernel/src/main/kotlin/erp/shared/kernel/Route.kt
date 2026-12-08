package erp.shared.kernel

import java.math.BigDecimal
import java.util.UUID

/** Tipo do parâmetro de uma etapa: tempo em minutos, material consumido ou informação em texto. */
enum class ParameterKind(override val key: String) : Keyed {
    TIME("time"),
    MATERIAL("material"),
    INFO("info"),
    ;

    override fun toString() = key
}

/** Parâmetro de uma etapa; só os campos do seu [kind] vêm preenchidos. */
data class StepParameter(
    val kind: ParameterKind,
    val name: String,
    val minutes: BigDecimal? = null,
    val materialId: UUID? = null,
    val unitId: UUID? = null,
    val quantity: BigDecimal? = null,
    val text: String? = null,
)

/** Etapa do roteiro. O JSON antigo guardava só o nome; ver o desserializador no `ValueJson`. */
data class RouteStep(val name: String, val sectorId: String? = null, val parameters: List<StepParameter> = emptyList())

/** Soma dos parâmetros de tempo da etapa. */
fun RouteStep.minutes(): BigDecimal = parameters.filter { it.kind == ParameterKind.TIME }.sumOf { it.minutes ?: BigDecimal.ZERO }

/** Parâmetros de material da etapa. */
fun RouteStep.materials(): List<StepParameter> = parameters.filter { it.kind == ParameterKind.MATERIAL }
