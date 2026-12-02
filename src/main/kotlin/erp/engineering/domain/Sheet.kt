package erp.engineering.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Duas placas são cortadas juntas em cada ciclo do laser. */
const val PLATES_PER_CUT = 2L

private val cuttingNames = listOf("cort", "laser")

/**
 * Linha de peça da ficha: quantidade por kit, roteiro em ordem e tempos por etapa.
 * Os parâmetros de corte calculam o tempo da etapa de corte pelo rendimento da placa.
 */
data class PieceLine(
    val partId: UUID,
    val quantity: Int,
    val steps: List<String>,
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val piecesPerCut: Int? = null,
    val minutesPerCut: BigDecimal? = null,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    /** Peças por ciclo de corte. Fichas antigas guardam só a capacidade por corte. */
    fun cutCapacity(): Long? = piecesPerPlate?.toLong()?.times(PLATES_PER_CUT) ?: piecesPerCut?.toLong()

    /**
     * Etapa que recebe o tempo calculado pelo rendimento do corte. O roteiro é texto livre;
     * a primeira etapa cujo nome menciona corte ou laser é a etapa de corte, ou a primeira etapa do roteiro.
     */
    fun cuttingStep(): String = steps.firstOrNull { step -> cuttingNames.any { step.contains(it, ignoreCase = true) } } ?: steps.first()

    /** Minutos por kit em cada etapa, com o corte derivado do rendimento quando os parâmetros existem. */
    fun minutesPerKit(): Map<String, BigDecimal> {
        val times = steps.associateWith { stageMinutes[it] ?: BigDecimal.ZERO }.toMutableMap()
        val capacity = cutCapacity() ?: return times
        val duration = minutesPerCut ?: return times
        times[cuttingStep()] = duration.multiply(quantity.toBigDecimal()).divide(capacity.toBigDecimal(), MathContext.DECIMAL128)
        return times
    }

    fun validate(position: Int) {
        ensure(quantity > 0 && steps.isNotEmpty() && steps.all { it.isNotBlank() }) { "Peça $position: confira quantidade e etapas" }
        ensure(stageMinutes.all { (step, time) -> step in steps && time.signum() >= 0 }) { "Tempo de etapa inválido" }
        ensure(piecesPerCut == null || piecesPerCut.toLong() == piecesPerPlate?.toLong()?.times(PLATES_PER_CUT)) {
            "O corte utiliza duas placas"
        }
        val cut = listOfNotNull(thicknessMm, minutesPerCut, piecesPerPlate?.toBigDecimal(), piecesPerCut?.toBigDecimal())
        ensure(cut.all { it.signum() > 0 }) { "Peça $position: parâmetros de corte devem ser positivos" }
    }
}

/** Consumo de matéria-prima por produto, na unidade de referência do material. */
data class MaterialLine(val materialId: UUID, val unitId: UUID, val quantity: BigDecimal)

/** Material intermediário que recebe a produção da ficha no estoque, no lugar de kits acabados. */
data class StockOutput(val materialId: UUID, val unitId: UUID)

/** Composição do produto: peças com roteiro, materiais e o destino opcional da produção. */
data class Sheet(val pieces: List<PieceLine>, val materials: List<MaterialLine>, val output: StockOutput? = null) {
    fun validate() {
        ensure(pieces.isNotEmpty()) { "Inclua uma peça" }
        ensure(pieces.distinctBy { it.partId }.size == pieces.size) { "Peça repetida" }
        materials.forEachIndexed { index, material ->
            ensure(material.quantity.fitsMaterialLedger()) {
                "Material ${index + 1}: informe uma quantidade positiva com até 12 inteiros e seis casas decimais"
            }
        }
        pieces.forEachIndexed { index, line -> line.validate(index + 1) }
    }
}
