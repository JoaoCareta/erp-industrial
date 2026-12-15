package erp.engineering.domain

import erp.shared.kernel.Limits
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.materials
import erp.shared.kernel.requireSheetQuantity
import erp.shared.kernel.requireTyped
import java.math.BigDecimal

/** Casas decimais dos minutos e dos parâmetros de corte da ficha. */
internal const val DECIMAL_PLACES = 6

internal fun BigDecimal.fits(max: BigDecimal) = this <= max && stripTrailingZeros().scale() <= DECIMAL_PLACES

/** Positivo e dentro de [max]; o nulo não serve. */
private fun BigDecimal?.positiveUpTo(max: BigDecimal) = this != null && signum() > 0 && fits(max)

/** Inteiro de um ciclo ("a cada", "rende", "sai de"): vazio ou de 1 a [SheetLimits.PIECES_PER_PLATE]. */
internal fun Int?.fitsCycle() = this == null || this in 1..SheetLimits.PIECES_PER_PLATE

/** Informativo de 1 a [SheetLimits.INFO] caracteres, já limpo. */
private fun String?.validInfo() = !isNullOrEmpty() && length <= SheetLimits.INFO && Text.clean(this) == this

/** Regras das etapas do roteiro, as da peça e as do produto: [label] abre a mensagem ("Peça 2", "Roteiro do produto"). */
internal object RouteRules {
    fun validate(steps: List<RouteStep>, label: String) {
        ensure(steps.all { it.name.isNotEmpty() && it.name.length <= Limits.STEP_NAME && Text.clean(it.name) == it.name }) {
            "$label: use nomes de etapa com até ${Limits.STEP_NAME} caracteres"
        }
        ensure(steps.map { it.name }.toSet().size == steps.size) { "$label: etapa repetida no roteiro" }
        steps.forEach { step ->
            ensure(step.parameters.size <= Limits.STEP_PARAMETERS) {
                "$label: use até ${Limits.STEP_PARAMETERS} parâmetros na etapa ${step.name}"
            }
            step.parameters.forEach { parameter(it, step.name, label) }
            ensure(step.materials().distinctBy { it.materialId }.size == step.materials().size) {
                "$label: material repetido na etapa ${step.name}"
            }
        }
    }

    private fun parameter(parameter: StepParameter, step: String, label: String) {
        ensure(parameter.name.isNotEmpty() && parameter.name.length <= Limits.STEP_NAME && Text.clean(parameter.name) == parameter.name) {
            "$label: use nomes de parâmetro com até ${Limits.STEP_NAME} caracteres na etapa $step"
        }
        when (parameter.kind) {
            ParameterKind.TIME -> {
                ensure(parameter.minutes.positiveUpTo(SheetLimits.MINUTES)) {
                    "$label: o tempo da etapa $step deve ser positivo, até ${SheetLimits.MINUTES} minutos com duas casas"
                }
                ensure(parameter.every.fitsCycle()) {
                    "$label: em a cada, use de 1 a ${SheetLimits.PIECES_PER_PLATE} na etapa $step"
                }
            }
            ParameterKind.MATERIAL -> ensure(
                parameter.materialId != null && parameter.unitId != null && parameter.quantity?.fitsMaterialLedger() == true,
            ) {
                "$label: informe material, unidade e uma quantidade positiva na etapa $step"
            }
            ParameterKind.NUMBER -> ensure(parameter.value.positiveUpTo(SheetLimits.NUMBER)) {
                "$label: o número ${parameter.name} da etapa $step deve ser positivo, até ${SheetLimits.NUMBER} com duas casas"
            }
            ParameterKind.INFO -> ensure(parameter.text.validInfo()) {
                "$label: o informativo da etapa $step deve ter de 1 a ${SheetLimits.INFO} caracteres"
            }
        }
    }
}

/**
 * A etapa da ficha da peça e da de subproduto não tem parâmetro Material (decisão D1): o material vai no insumo da peça, com
 * "Consumido em", ou na matéria-prima do subproduto. Só Tempo e Informativo.
 */
internal fun requireNoStepMaterial(owner: String, steps: List<RouteStep>, instead: String) {
    val withMaterial = steps.firstOrNull { it.materials().isNotEmpty() }
    ensure(withMaterial == null) { "$owner: a etapa ${withMaterial?.name} não leva material; $instead" }
}

/**
 * Roteiro de [owner] ("Peça 2", "Subproduto"): as regras das etapas ([RouteRules]) e o tempo antigo ([stageMinutes]) só em etapa
 * dele, com teto. Quantas etapas o roteiro precisa ter fica com quem chama.
 */
internal fun requireRoute(owner: String, steps: List<RouteStep>, stageMinutes: Map<String, BigDecimal>) {
    RouteRules.validate(steps, owner)
    ensure(stageMinutes.all { (step, time) -> steps.any { it.name == step } && time.signum() >= 0 && time.fits(SheetLimits.MINUTES) }) {
        "Tempo de etapa inválido: até ${SheetLimits.MINUTES} minutos com duas casas"
    }
}

/**
 * Os decimais digitados das [steps] e os [values] do resto da ficha, cada um com no máximo duas casas (ADR 0016), e as
 * [quantities] de matéria-prima, com as do material das etapas, com no máximo quatro (ADR 0018).
 */
private fun requireTyped(steps: List<RouteStep>, values: List<BigDecimal?>, quantities: List<BigDecimal?>) {
    val parameters = steps.flatMap { it.parameters }
    (values + parameters.flatMap { listOf(it.minutes, it.value) }).forEach { it?.requireTyped() }
    (quantities + parameters.map { it.quantity }).forEach { it?.requireSheetQuantity() }
}

/**
 * A ficha como a pessoa a envia (rascunho novo ou editado): cada decimal com no máximo duas casas (ADR 0016), a quantidade de
 * material com quatro (ADR 0018). Fica fora do [Sheet.validate], que segue aceitando as seis casas da ficha salva antes, para
 * publicar, republicar e converter o que já existe.
 */
fun Sheet.typed(): Sheet = also {
    val lines = pieces.flatMap { listOf(it.thicknessMm, it.minutesPerCut) + it.stageMinutes.values }
    requireTyped(pieces.flatMap { it.steps } + productSteps, lines, materials.map { it.quantity })
}

/** Como [Sheet.typed], para a ficha da peça. */
fun PartSheet.typed(): PartSheet = also {
    requireTyped(steps, stageMinutes.values + listOf(thicknessMm, minutesPerCut), inputs.map { it.perPiece })
}

/** Como [Sheet.typed], para a ficha do subproduto. */
fun SubproductSheet.typed(): SubproductSheet = also { requireTyped(steps, stageMinutes.values.toList(), materials.map { it.perUnit }) }
