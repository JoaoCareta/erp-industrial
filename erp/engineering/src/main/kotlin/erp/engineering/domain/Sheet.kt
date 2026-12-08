package erp.engineering.domain

import erp.access.api.PlantSector
import erp.engineering.api.SHEET_LINES
import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.fitsMaterialLedger
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Duas placas são cortadas juntas em cada ciclo do laser. */
const val PLATES_PER_CUT = 2L

private val cuttingNames = listOf("cort", "laser")

/**
 * Linha de peça da ficha: quantidade por kit e, no formato antigo, roteiro em ordem, tempos por etapa e parâmetros de corte,
 * que calculam o tempo da etapa de corte pelo rendimento da placa. A linha sem roteiro é a peça pela ficha publicada dela
 * (composição, 4.1): etapas, corte, minutos e insumos vêm da ficha da peça.
 */
data class PieceLine(
    val partId: UUID,
    val quantity: Int,
    val steps: List<String> = emptyList(),
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val piecesPerCut: Int? = null,
    val minutesPerCut: BigDecimal? = null,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    /** Peças por ciclo de corte. Fichas antigas guardam só a capacidade por corte. */
    fun cutCapacity(): Long? = piecesPerPlate?.toLong()?.times(PLATES_PER_CUT) ?: piecesPerCut?.toLong()

    fun cuttingStep(): String = cuttingStep(steps)

    /** Minutos por kit em cada etapa, com o corte derivado do rendimento quando os parâmetros existem. */
    fun minutesPerKit(): Map<String, BigDecimal> = routeMinutes(steps, stageMinutes, quantity.toBigDecimal(), cutCapacity(), minutesPerCut)

    /** A linha do formato antigo traz o roteiro; a sem roteiro segue a ficha publicada da peça. */
    fun routed(): Boolean = steps.isNotEmpty()

    fun validate(position: Int) {
        ensure(quantity in 1..SheetLimits.PIECES_PER_KIT && steps.size <= SheetLimits.STEPS) {
            "Peça $position: confira a quantidade e use de 1 a ${SheetLimits.STEPS} etapas"
        }
        ensure(routed() || stageMinutes.isEmpty() && listOfNotNull(thicknessMm, piecesPerPlate, piecesPerCut, minutesPerCut).isEmpty()) {
            "Peça $position: o roteiro e o corte vêm da ficha da peça"
        }
        requireRoute("Peça $position", steps, stageMinutes)
        ensure(piecesPerCut == null || piecesPerCut.toLong() == piecesPerPlate?.toLong()?.times(PLATES_PER_CUT)) {
            "O corte utiliza duas placas"
        }
        requireCut("Peça $position", thicknessMm, minutesPerCut, piecesPerPlate, piecesPerCut)
    }
}

/**
 * Etapa que recebe o tempo calculado pelo rendimento do corte. O roteiro é texto livre;
 * a primeira etapa cujo nome menciona corte ou laser é a etapa de corte, ou a primeira etapa do roteiro.
 */
internal fun cuttingStep(steps: List<String>): String =
    steps.firstOrNull { step -> cuttingNames.any { step.contains(it, ignoreCase = true) } } ?: steps.first()

/** Minutos de [quantity] peças em cada etapa; com [capacity] peças por corte de [minutesPerCut], o corte sai do rendimento. */
internal fun routeMinutes(
    steps: List<String>,
    stageMinutes: Map<String, BigDecimal>,
    quantity: BigDecimal,
    capacity: Long?,
    minutesPerCut: BigDecimal?,
): Map<String, BigDecimal> {
    val times = steps.associateWith { stageMinutes[it] ?: BigDecimal.ZERO }.toMutableMap()
    if (capacity == null || minutesPerCut == null) return times
    times[cuttingStep(steps)] = minutesPerCut.multiply(quantity).divide(capacity.toBigDecimal(), MathContext.DECIMAL128)
    return times
}

/** Parâmetros de corte de [owner] ("Peça 2", "Peça"): positivos, com teto e até seis casas. */
internal fun requireCut(
    owner: String,
    thicknessMm: BigDecimal?,
    minutesPerCut: BigDecimal?,
    piecesPerPlate: Int?,
    piecesPerCut: Int? = null,
) {
    val cut = listOfNotNull(thicknessMm, minutesPerCut, piecesPerPlate?.toBigDecimal(), piecesPerCut?.toBigDecimal())
    ensure(cut.all { it.signum() > 0 }) { "$owner: parâmetros de corte devem ser positivos" }
    ensure(
        thicknessMm?.fits(SheetLimits.THICKNESS_MM) != false && minutesPerCut?.fits(SheetLimits.MINUTES) != false &&
            (piecesPerPlate ?: 0) <= SheetLimits.PIECES_PER_PLATE,
    ) {
        "$owner: confira espessura, minutos por corte e peças por placa"
    }
}

/** Consumo de matéria-prima por produto, na unidade de referência do material. */
data class MaterialLine(val materialId: UUID, val unitId: UUID, val quantity: BigDecimal)

/** Material intermediário que recebe a produção da ficha no estoque, no lugar de kits acabados. */
data class StockOutput(val materialId: UUID, val unitId: UUID)

/** Tetos da ficha (auditoria N4 e N9): acima deles o valor é erro de digitação ou abuso. */
object SheetLimits {
    const val LINES = SHEET_LINES
    const val STEPS = 50
    const val PIECES_PER_KIT = 100_000
    const val PIECES_PER_PLATE = 100_000
    val MINUTES = BigDecimal("100000")
    val THICKNESS_MM = BigDecimal("1000")
}

/** Casas decimais dos minutos e dos parâmetros de corte da ficha. */
internal const val DECIMAL_PLACES = 6

private fun BigDecimal.fits(max: BigDecimal) = this <= max && stripTrailingZeros().scale() <= DECIMAL_PLACES

/** Roteiro de [owner] ("Peça 2", "Subproduto"): nomes de etapa limpos e sem repetição, tempo só em etapa dele e com teto. */
internal fun requireRoute(owner: String, steps: List<String>, stageMinutes: Map<String, BigDecimal>) {
    ensure(steps.all { it.isNotEmpty() && it.length <= Limits.STEP_NAME && Text.clean(it) == it }) {
        "$owner: use nomes de etapa com até ${Limits.STEP_NAME} caracteres"
    }
    ensure(steps.toSet().size == steps.size) { "$owner: etapa repetida no roteiro" }
    ensure(stageMinutes.all { (step, time) -> step in steps && time.signum() >= 0 && time.fits(SheetLimits.MINUTES) }) {
        "Tempo de etapa inválido: até ${SheetLimits.MINUTES} minutos com seis casas"
    }
}

/** Composição do produto: peças com roteiro, materiais e o destino opcional da produção. */
data class Sheet(val pieces: List<PieceLine>, val materials: List<MaterialLine>, val output: StockOutput? = null) {
    /** Os cadastros que a ficha cita: peças, materiais e unidades das linhas e o intermediário que ela produz. */
    fun references(): Set<UUID> = pieces.map { it.partId }.toSet() + materials.flatMap { listOf(it.materialId, it.unitId) } +
        listOfNotNull(output?.materialId, output?.unitId)

    fun validate() {
        ensure(pieces.isNotEmpty()) { "Inclua uma peça" }
        ensure(pieces.size + materials.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} linhas na ficha" }
        ensure(pieces.distinctBy { it.partId }.size == pieces.size) { "Peça repetida" }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Material repetido" }
        ensure(output == null || materials.none { it.materialId == output.materialId }) {
            "A ficha não pode consumir o material que ela mesma produz"
        }
        materials.forEachIndexed { index, material ->
            ensure(material.quantity.fitsMaterialLedger()) {
                "Material ${index + 1}: informe uma quantidade positiva com até 12 inteiros e seis casas decimais"
            }
        }
        pieces.forEachIndexed { index, line -> line.validate(index + 1) }
    }
}

/** Etapas que o roteiro oferece além das padrão. */
object Routing {
    /** Setores da fábrica marcados como etapa da produção, pelo nome, na ordem alfabética do português. */
    fun sectorSteps(sectors: List<PlantSector>): List<String> =
        sectors.filter { it.productionStep }.map { it.name }.sortedWith(Text.ALPHABETICAL)
}

/**
 * Composição entre fichas publicadas: cada material consumido aponta para o material que a ficha produz. Publicar
 * uma ficha que fecha um ciclo faria uma OS gerar material do nada (auditoria N2).
 */
object Composition {
    /**
     * [uses] liga cada material consumido às saídas das fichas que o consomem, sem a ficha sendo publicada. [inputs] são os
     * materiais que a ficha consome: os itens diretos e, na peça pela ficha dela, os insumos da peça (composição, 4.2).
     */
    fun requireAcyclic(sheet: Sheet, uses: Map<UUID, Set<UUID>>, inputs: Set<UUID> = sheet.materials.map { it.materialId }.toSet()) {
        val output = sheet.output?.materialId ?: return
        val seen = mutableSetOf<UUID>()
        val pending = ArrayDeque(listOf(output))
        while (pending.isNotEmpty()) {
            val material = pending.removeFirst()
            if (material in inputs) conflict("A ficha forma um ciclo com outra ficha publicada")
            if (seen.add(material)) pending.addAll(uses[material].orEmpty())
        }
    }

    /**
     * A saída da ficha vira subproduto; a matéria-prima da ficha publicada de um subproduto ([inSubproductSheet]) não pode
     * sê-lo, porque não existe subproduto de subproduto (composição, decisão 3). A ficha de kit, sem saída, nem pergunta.
     */
    fun requireOutputNotRaw(sheet: Sheet, inSubproductSheet: (UUID) -> Boolean) {
        val output = sheet.output?.materialId ?: return
        ensureNoConflict(!inSubproductSheet(output)) {
            "O material de saída entra na ficha publicada de um subproduto e não pode ser produzido por esta ficha"
        }
    }
}
