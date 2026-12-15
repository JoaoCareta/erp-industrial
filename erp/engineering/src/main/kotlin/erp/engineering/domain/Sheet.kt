package erp.engineering.domain

import erp.access.api.PlantSector
import erp.engineering.api.SHEET_LINES
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.materials
import erp.shared.kernel.minutes
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import java.util.UUID

/** Duas placas são cortadas juntas em cada ciclo do laser. */
const val PLATES_PER_CUT = 2L

private val cuttingNames = listOf("cort", "laser")

/**
 * Linha de peça da ficha: quantidade por kit e, no formato antigo, roteiro em ordem, tempos por etapa e parâmetros de corte,
 * que calculam o tempo da etapa de corte pelo rendimento da placa. A linha sem roteiro é a peça pela ficha publicada dela
 * (composição, 4.1): etapas, corte, minutos e insumos vêm da ficha da peça. O tempo da etapa é a soma dos parâmetros de
 * tempo mais o [stageMinutes] das fichas antigas.
 */
data class PieceLine(
    val partId: UUID,
    val quantity: Int,
    val steps: List<RouteStep> = emptyList(),
    val thicknessMm: BigDecimal? = null,
    val piecesPerPlate: Int? = null,
    val piecesPerCut: Int? = null,
    val minutesPerCut: BigDecimal? = null,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    /** Peças por ciclo de corte. Fichas antigas guardam só a capacidade por corte. */
    fun cutCapacity(): Long? = piecesPerPlate?.toLong()?.times(PLATES_PER_CUT) ?: piecesPerCut?.toLong()

    fun cuttingStep(): String = cuttingStep(steps)

    /**
     * Minutos por kit em cada etapa. Com os parâmetros de corte, a etapa de corte leva o tempo calculado pelo rendimento
     * mais os parâmetros de tempo dela, e o [stageMinutes] antigo dela é ignorado.
     */
    fun minutesPerKit(): Map<String, BigDecimal> = routeMinutes(steps, stageMinutes, quantity.toBigDecimal(), cutCapacity(), minutesPerCut)

    /** [minutesPerKit] por peça: o tempo da linha vale para as [quantity] peças do kit. */
    fun minutesPerPiece(): Map<String, BigDecimal> =
        minutesPerKit().mapValues { it.value.divide(quantity.toBigDecimal(), MathContext.DECIMAL128) }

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
 * Etapa que recebe o tempo calculado pelo rendimento do corte: a primeira marcada pelo setor de corte a laser ([RouteStep.cutting]).
 * Sem marca (ficha antiga ou setor ainda não marcado), a primeira etapa cujo nome menciona corte ou laser, ou a primeira do roteiro.
 */
internal fun cuttingStep(steps: List<RouteStep>): String = steps.firstOrNull { it.cutting }?.name
    ?: steps.firstOrNull { step -> cuttingNames.any { step.name.contains(it, ignoreCase = true) } }?.name
    ?: steps.first().name

/**
 * Minutos de [quantity] peças em cada etapa: o [stageMinutes] antigo mais os parâmetros de tempo. Com [capacity] peças por corte de
 * [minutesPerCut], o corte é o calculado pelo rendimento mais os parâmetros de tempo dele, e o [stageMinutes] antigo dele é ignorado.
 */
internal fun routeMinutes(
    steps: List<RouteStep>,
    stageMinutes: Map<String, BigDecimal>,
    quantity: BigDecimal,
    capacity: Long?,
    minutesPerCut: BigDecimal?,
): Map<String, BigDecimal> {
    val times = steps.associate { it.name to (stageMinutes[it.name] ?: BigDecimal.ZERO) + it.minutes() }.toMutableMap()
    if (capacity == null || minutesPerCut == null) return times
    val cutting = cuttingStep(steps)
    val calculated = minutesPerCut.multiply(quantity).divide(capacity.toBigDecimal(), MathContext.DECIMAL128)
    times[cutting] = calculated + steps.first { it.name == cutting }.minutes()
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
    const val INFO = 80
    const val PIECES_PER_KIT = 100_000
    const val PIECES_PER_PLATE = 100_000
    val MINUTES = BigDecimal("100000")
    val NUMBER = BigDecimal("100000")
    val THICKNESS_MM = BigDecimal("1000")
}

/**
 * Composição do produto: peças, materiais, o destino opcional da produção e as etapas do produto inteiro (embalagem,
 * conferência), que valem uma vez por kit.
 */
data class Sheet(
    val pieces: List<PieceLine>,
    val materials: List<MaterialLine>,
    val output: StockOutput? = null,
    val productSteps: List<RouteStep> = emptyList(),
) {
    private fun allSteps(): List<RouteStep> = pieces.flatMap { it.steps } + productSteps

    private fun consumption(): List<MaterialLine> = materials + allSteps().flatMap { step ->
        // Parâmetro incompleto fica de fora: quem recusa é o validate(), com a mensagem da etapa.
        step.materials().mapNotNull { p ->
            MaterialLine(p.materialId ?: return@mapNotNull null, p.unitId ?: return@mapNotNull null, p.quantity ?: return@mapNotNull null)
        }
    }

    /**
     * Materiais consumidos por kit: a lista do produto, depois os das etapas (peças e produto), somados por material
     * na ordem da primeira aparição.
     */
    fun materialTotals(): List<MaterialLine> {
        val totals = LinkedHashMap<UUID, MaterialLine>()
        consumption().forEach { line -> totals.merge(line.materialId, line) { a, b -> a.copy(quantity = a.quantity + b.quantity) } }
        return totals.values.toList()
    }

    /** Os cadastros que a ficha cita: peças, materiais e unidades das linhas e das etapas e o intermediário que ela produz. */
    fun references(): Set<UUID> = pieces.map { it.partId }.toSet() + materialTotals().flatMap { listOf(it.materialId, it.unitId) } +
        listOfNotNull(output?.materialId, output?.unitId)

    /** Recusa a ficha com uma etapa sem setor conhecido ([known] diz se o setor da etapa existe), nomeando a primeira. */
    fun requireSectors(known: (RouteStep) -> Boolean) = Routing.requireSectors(allSteps(), known)

    fun validate() {
        ensure(pieces.isNotEmpty()) { "Inclua uma peça" }
        ensure(pieces.size + materials.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} linhas na ficha" }
        ensure(pieces.distinctBy { it.partId }.size == pieces.size) { "Peça repetida" }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Material repetido" }
        pieces.forEachIndexed { index, line -> line.validate(index + 1) }
        ensure(productSteps.size <= SheetLimits.STEPS) { "Roteiro do produto: use até ${SheetLimits.STEPS} etapas" }
        RouteRules.validate(productSteps, "Roteiro do produto")
        val totals = materialTotals()
        ensure(output == null || totals.none { it.materialId == output.materialId }) {
            "A ficha não pode consumir o material que ela mesma produz"
        }
        ensure(consumption().groupBy { it.materialId }.values.all { lines -> lines.distinctBy { it.unitId }.size == 1 }) {
            "Use a mesma unidade em todas as linhas de um material"
        }
        totals.forEachIndexed { index, material ->
            ensure(material.quantity.fitsMaterialLedger()) {
                "Material ${index + 1}: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais"
            }
        }
    }
}

/** Etapas que o roteiro oferece além das padrão. */
object Routing {
    /** Setores da fábrica marcados como etapa da produção, na ordem alfabética do português. */
    fun sectorSteps(sectors: List<PlantSector>): List<PlantSector> =
        sectors.filter { it.productionStep }.sortedWith(compareBy(Text.ALPHABETICAL) { it.name })

    /**
     * Etapa com setor conhecido: o `sectorId` é de um setor de produção da fábrica ou (sem setor ou com setor de outra
     * fábrica) o nome casa com o id ou o nome de um único setor, como o Kanban resolve (`StageSectors`).
     */
    fun knownSector(sectors: List<PlantSector>): (RouteStep) -> Boolean {
        val ids = sectors.filter { it.productionStep }.map { it.id }.toSet()
        val byName = sectors.flatMap { listOf(it.id, it.name).map { key -> key.trim().lowercase(Locale.ROOT) to it.id } }
            .groupBy({ it.first }, { it.second }).filterValues { it.distinct().size == 1 }.keys
        return { step -> step.sectorId in ids || step.name.trim().lowercase(Locale.ROOT) in byName }
    }

    /** Recusa [steps] com uma etapa sem setor conhecido ([known]), nomeando a primeira; vale para toda ficha (D3). */
    fun requireSectors(steps: List<RouteStep>, known: (RouteStep) -> Boolean) {
        steps.firstOrNull { !known(it) }?.let { conflict("Escolha o setor da etapa ${it.name}") }
    }
}

/**
 * Composição entre fichas publicadas: cada material consumido aponta para o material que a ficha produz. Publicar
 * uma ficha que fecha um ciclo faria uma OS gerar material do nada (auditoria N2).
 */
object Composition {
    /**
     * [uses] liga cada material consumido às saídas das fichas que o consomem, sem a ficha sendo publicada. [inputs] são os
     * materiais que a ficha consome: os itens diretos, os das etapas e, na peça pela ficha dela, os insumos da peça
     * (composição, 4.2).
     */
    fun requireAcyclic(
        sheet: Sheet,
        uses: Map<UUID, Set<UUID>>,
        inputs: Set<UUID> = sheet.materialTotals().map { it.materialId }.toSet(),
    ) {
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
