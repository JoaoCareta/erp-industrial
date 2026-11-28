package erp.engineering.domain

import erp.fitsMaterialLedger
import java.util.UUID
import java.math.BigDecimal

data class PieceLine(val partId: UUID, val quantity: Int, val steps: List<String>,
                     val thicknessMm: BigDecimal? = null, val piecesPerPlate: Int? = null,
                     val piecesPerCut: Int? = null, val minutesPerCut: BigDecimal? = null,
                     val stageMinutes: Map<String, BigDecimal> = emptyMap()) {
    /** Two plates are cut together. Older sheets may store only the capacity per cut. */
    fun cutCapacity(): Long? = piecesPerPlate?.toLong()?.times(2) ?: piecesPerCut?.toLong()
    fun minutesPerKit(): Map<String, BigDecimal> {
        val times = steps.associateWith { stageMinutes[it] ?: BigDecimal.ZERO }.toMutableMap()
        val capacity = cutCapacity() ?: return times
        val duration = minutesPerCut ?: return times
        val cutting = steps.firstOrNull { it.contains("cort",true) || it.contains("laser",true) } ?: steps.first()
        times[cutting] = duration.multiply(quantity.toBigDecimal()).divide(capacity.toBigDecimal(), java.math.MathContext.DECIMAL128)
        return times
    }
}
data class MaterialLine(val materialId: UUID, val unitId: UUID, val quantity: BigDecimal)
data class StockOutput(val materialId: UUID, val unitId: UUID)
data class Sheet(val pieces: List<PieceLine>, val materials: List<MaterialLine>, val output: StockOutput? = null) {
    fun validate() {
        require(pieces.isNotEmpty()) { "Inclua uma peça" }
        require(pieces.distinctBy { it.partId }.size == pieces.size) { "Peça repetida" }
        materials.forEachIndexed { index, material ->
            require(material.quantity.fitsMaterialLedger()) {
                "Material ${index+1}: informe uma quantidade positiva com até 12 inteiros e seis casas decimais"
            }
        }
        pieces.forEachIndexed { i, line ->
            require(line.quantity > 0 && line.steps.isNotEmpty() && line.steps.all { it.isNotBlank() }) { "Peça ${i+1}: confira quantidade e etapas" }
            require(line.stageMinutes.all { (step,time) -> step in line.steps && time.signum() >= 0 }) { "Tempo de etapa inválido" }
            require(line.piecesPerCut == null || line.piecesPerCut.toLong() == line.piecesPerPlate?.toLong()?.times(2)) {
                "O corte utiliza duas placas"
            }
            val cut = listOfNotNull(line.thicknessMm, line.minutesPerCut, line.piecesPerPlate?.toBigDecimal(), line.piecesPerCut?.toBigDecimal())
            require(cut.all { it.signum() > 0 }) { "Peça ${i+1}: parâmetros de corte devem ser positivos" }
        }
    }
}
