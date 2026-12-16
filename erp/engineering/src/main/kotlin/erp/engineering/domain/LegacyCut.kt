package erp.engineering.domain

import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import java.math.BigDecimal
import java.util.UUID

/** Duas placas eram cortadas juntas em cada ciclo do laser. */
private const val PLATES_PER_CUT = 2

private val cuttingNames = listOf("cort", "laser")

/**
 * O corte a laser que o sistema tinha fixo, como as fichas gravadas até 15/12/2026 o guardam (ADR 0023): a etapa marcada pelo
 * setor ([marked]), os insumos marcados como placa do corte ([plates]) e os parâmetros do bloco. Só este arquivo e o `SheetJson`
 * o conhecem: a ficha lida sai com os mesmos números nos campos do cliente (Tempo "a cada", rendimento e Número), e a gravada
 * não é reescrita (ADR 0004).
 */
data class LegacyCut(
    val marked: String? = null,
    val plates: Set<UUID> = emptySet(),
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val piecesPerCut: Int? = null,
    val minutesPerCut: BigDecimal? = null,
) {
    /** Peças por ciclo de corte. As fichas mais antigas guardam só a capacidade por corte, que já conta as duas placas. */
    private val capacity: Long? = piecesPerPlate?.toLong()?.times(PLATES_PER_CUT) ?: piecesPerCut?.toLong()

    /** Minutos do ciclo e peças dele, quando a ficha tem os dois; só um deles nunca fez conta. */
    private val cycle: Pair<BigDecimal, Long>? = minutesPerCut?.let { minutes -> capacity?.let { minutes to it } }

    fun part(sheet: PartSheet): PartSheet {
        val step = cuttingStep(sheet.steps) ?: return sheet
        return sheet.copy(
            inputs = sheet.inputs.map {
                if (it.materialId in plates) {
                    it.copy(piecesPerUnit = piecesPerPlate, unitsPerCycle = PLATES_PER_CUT, step = it.step ?: step)
                } else {
                    it
                }
            },
            steps = translated(sheet.steps, step, 1),
            stageMinutes = remaining(sheet.stageMinutes, step),
        )
    }

    /** A linha do formato antigo guarda o tempo por kit, então o ciclo dela conta kits; a linha sem roteiro não tem corte. */
    fun line(line: PieceLine): PieceLine {
        val step = cuttingStep(line.steps) ?: return line
        return line.copy(steps = translated(line.steps, step, line.quantity), stageMinutes = remaining(line.stageMinutes, step))
    }

    /** A etapa que levava o corte: a marcada; sem marca, a primeira que cita corte ou laser, ou a primeira do roteiro. */
    private fun cuttingStep(steps: List<RouteStep>): String? = steps.firstOrNull { it.name == marked }?.name
        ?: steps.firstOrNull { step -> cuttingNames.any { step.name.contains(it, ignoreCase = true) } }?.name
        ?: steps.firstOrNull()?.name

    /** Com o bloco completo, o minuto antigo da etapa de corte já ficava fora da conta. */
    private fun remaining(minutes: Map<String, BigDecimal>, step: String) = if (cycle == null) minutes else minutes - step

    private fun translated(steps: List<RouteStep>, cutting: String, quantity: Int) = steps.map { step ->
        val cut = if (step.name == cutting) parameters(quantity) else emptyList()
        step.copy(parameters = step.parameters + cut.map { it.besides(step.parameters) })
    }

    private fun parameters(quantity: Int): List<StepParameter> {
        val cut = cycle?.let { (minutes, pieces) -> listOf(time(minutes, pieces, quantity)) } ?: listOfNotNull(
            number("Minutos por corte", minutesPerCut),
            number("Peças por placa", piecesPerPlate?.toBigDecimal()),
            number("Peças por corte", piecesPerCut?.takeIf { piecesPerPlate == null }?.toBigDecimal()),
        )
        return cut + listOfNotNull(number("Espessura (mm)", thicknessMm))
    }

    /** O ciclo em unidades da ficha: 98 peças a 2 por kit são 49 kits; se não dividem, os minutos é que se multiplicam. */
    private fun time(minutes: BigDecimal, pieces: Long, quantity: Int): StepParameter {
        val whole = quantity > 0 && pieces % quantity == 0L
        return StepParameter(
            ParameterKind.TIME,
            "Tempo de corte",
            minutes = if (whole) minutes else minutes * quantity.toBigDecimal(),
            every = (if (whole) pieces / quantity else pieces).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        )
    }

    private fun number(name: String, value: BigDecimal?) = value?.let { StepParameter(ParameterKind.NUMBER, name, value = it) }

    private fun StepParameter.besides(own: List<StepParameter>) =
        if (own.any { it.name.equals(name, ignoreCase = true) }) copy(name = "$name (laser)") else this
}
