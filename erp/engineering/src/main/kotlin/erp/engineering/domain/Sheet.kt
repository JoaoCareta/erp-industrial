package erp.engineering.domain

import com.fasterxml.jackson.annotation.JsonInclude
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

/**
 * Linha de peça da ficha: quantidade por kit e, no formato antigo, roteiro em ordem e tempos por etapa. A linha sem roteiro é a
 * peça pela ficha publicada dela (composição, 4.1): etapas, minutos e insumos vêm da ficha da peça.
 */
data class PieceLine(
    val partId: UUID,
    val quantity: Int,
    val steps: List<RouteStep> = emptyList(),
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    /** Minutos por kit em cada etapa. */
    fun minutesPerKit(): Map<String, BigDecimal> = routeMinutes(steps, stageMinutes)

    /** [minutesPerKit] por peça: o tempo da linha vale para as [quantity] peças do kit. */
    fun minutesPerPiece(): Map<String, BigDecimal> =
        minutesPerKit().mapValues { it.value.divide(quantity.toBigDecimal(), MathContext.DECIMAL128) }

    /** A linha do formato antigo traz o roteiro; a sem roteiro segue a ficha publicada da peça. */
    fun routed(): Boolean = steps.isNotEmpty()

    fun validate(position: Int) {
        ensure(quantity in 1..SheetLimits.PIECES_PER_KIT && steps.size <= SheetLimits.STEPS) {
            "Peça $position: confira a quantidade e use de 1 a ${SheetLimits.STEPS} etapas"
        }
        ensure(routed() || stageMinutes.isEmpty()) { "Peça $position: o roteiro vem da ficha da peça" }
        requireRoute("Peça $position", steps, stageMinutes)
    }
}

/** Minutos de cada etapa, por unidade da ficha: o [stageMinutes] das fichas antigas mais os parâmetros de tempo. */
internal fun routeMinutes(steps: List<RouteStep>, stageMinutes: Map<String, BigDecimal>): Map<String, BigDecimal> =
    steps.associate { it.name to (stageMinutes[it.name] ?: BigDecimal.ZERO) + it.minutes() }

/** Consumo de matéria-prima por produto, na unidade de referência do material. */
data class MaterialLine(val materialId: UUID, val unitId: UUID, val quantity: BigDecimal)

/** Linha de produto da ficha do kit (ADR 0028): o produto acabado e quantas unidades dele vão em uma unidade do kit. */
data class BundleLine(val productId: UUID, val quantity: Int) {
    fun validate(position: Int) = ensure(quantity in 1..SheetLimits.PIECES_PER_KIT) {
        "Produto $position: informe de 1 a ${SheetLimits.PIECES_PER_KIT} por unidade do kit"
    }
}

/** Material intermediário que recebe a produção da ficha no estoque, no lugar de kits acabados. */
data class StockOutput(val materialId: UUID, val unitId: UUID)

/** Tetos da ficha (auditoria N4 e N9): acima deles o valor é erro de digitação ou abuso. */
object SheetLimits {
    const val LINES = SHEET_LINES
    const val STEPS = 50
    const val INFO = 80
    const val PIECES_PER_KIT = 100_000
    const val PER_CYCLE = 100_000
    val MINUTES = BigDecimal("100000")
    val NUMBER = BigDecimal("100000")
}

/** A recusa da ficha, de produto ou de subproduto, que leva o material que ela produz. */
internal const val SELF_CONSUMING = "A ficha não pode consumir o material que ela mesma produz"

/**
 * Composição do produto: peças, materiais, o destino opcional da produção e as etapas do produto inteiro (embalagem,
 * conferência), que valem uma vez por kit. A ficha do kit (ADR 0028) troca as peças pelos produtos acabados ([bundleLines]).
 */
data class Sheet(
    val pieces: List<PieceLine>,
    val materials: List<MaterialLine>,
    val output: StockOutput? = null,
    val productSteps: List<RouteStep> = emptyList(),
    /** Vazia, fora do corpo: as fichas de produto gravadas antes do kit continuam iguais. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY) val bundleLines: List<BundleLine> = emptyList(),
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

    /**
     * Os cadastros que a ficha cita: peças, produtos do kit, materiais e unidades das linhas e das etapas e o intermediário que
     * ela produz.
     */
    fun references(): Set<UUID> = pieces.map { it.partId }.toSet() + bundleLines.map { it.productId } +
        materialTotals().flatMap { listOf(it.materialId, it.unitId) } + listOfNotNull(output?.materialId, output?.unitId)

    /** Recusa a ficha com uma etapa sem setor conhecido ([known] diz se o setor da etapa existe), nomeando a primeira. */
    fun requireSectors(known: (RouteStep) -> Boolean) = Routing.requireSectors(allSteps(), known)

    /** A ficha do produto ou, com [bundle], a do kit (ADR 0028). */
    fun validate(bundle: Boolean = false) {
        if (bundle) validateBundle() else validatePieces()
        ensure(pieces.size + materials.size + bundleLines.size <= SheetLimits.LINES) {
            "Use no máximo ${SheetLimits.LINES} linhas na ficha"
        }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Material repetido" }
        val route = if (bundle) "Roteiro do kit" else "Roteiro do produto"
        ensure(productSteps.size <= SheetLimits.STEPS) { "$route: use até ${SheetLimits.STEPS} etapas" }
        RouteRules.validate(productSteps, route)
        val totals = materialTotals()
        ensure(output == null || totals.none { it.materialId == output.materialId }) { SELF_CONSUMING }
        ensure(consumption().groupBy { it.materialId }.values.all { lines -> lines.distinctBy { it.unitId }.size == 1 }) {
            "Use a mesma unidade em todas as linhas de um material"
        }
        totals.forEachIndexed { index, material ->
            ensure(material.quantity.fitsMaterialLedger()) {
                "Material ${index + 1}: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais"
            }
        }
    }

    private fun validatePieces() {
        ensure(bundleLines.isEmpty()) { "Só a ficha do kit leva produtos" }
        ensure(pieces.isNotEmpty()) { "Inclua uma peça" }
        ensure(pieces.distinctBy { it.partId }.size == pieces.size) { "Peça repetida" }
        pieces.forEachIndexed { index, line -> line.validate(index + 1) }
    }

    /** Sem etapa, a matéria-prima do kit não teria quando baixar e a montagem não passaria pelo Kanban. */
    private fun validateBundle() {
        ensure(pieces.isEmpty()) { "A ficha do kit leva produtos, não peças" }
        ensure(output == null) { "O kit vai para o estoque de acabados" }
        ensure(bundleLines.isNotEmpty()) { "Inclua um produto no kit" }
        ensure(productSteps.isNotEmpty()) { "Inclua uma etapa no roteiro do kit" }
        ensure(bundleLines.distinctBy { it.productId }.size == bundleLines.size) { "Produto repetido" }
        bundleLines.forEachIndexed { index, line -> line.validate(index + 1) }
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
    ) = requireAcyclic(sheet.output?.materialId, inputs, uses)

    /**
     * A ficha que produz [output] com os [inputs], a do produto com destino ou a do subproduto (ADR 0027): nenhum insumo é feito,
     * direta ou indiretamente, com o que ela produz. Sem [output] (a ficha de kit), nada a conferir.
     */
    fun requireAcyclic(output: UUID?, inputs: Set<UUID>, uses: Map<UUID, Set<UUID>>) {
        val seen = mutableSetOf<UUID>()
        val pending = ArrayDeque(listOfNotNull(output))
        while (pending.isNotEmpty()) {
            val material = pending.removeFirst()
            if (material in inputs) conflict("A ficha forma um ciclo com outra ficha publicada")
            if (seen.add(material)) pending.addAll(uses[material].orEmpty())
        }
    }
}
