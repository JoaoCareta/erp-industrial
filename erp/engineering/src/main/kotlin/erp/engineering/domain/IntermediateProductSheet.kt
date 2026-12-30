package erp.engineering.domain

import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedCut
import erp.engineering.api.PublishedInput
import erp.engineering.api.PublishedOutput
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.PublishedRequirement
import erp.shared.kernel.Limits
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.minutes
import erp.shared.kernel.notFound
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

/**
 * Insumo do produto intermediário, matéria-prima ou outro produto intermediário, na unidade de referência do cadastro dele: a quantidade por unidade
 * do produto intermediário ou o rendimento (1 GL rende [unitsYielded] = 270 placas). O rendimento não tem "sai de": a OS leva a fração
 * exata, e não a unidade inteira. [step] é a etapa em que ele é consumido ("Consumido em"); sem ela, a primeira.
 */
data class IntermediateProductMaterial(
    val materialId: UUID,
    val unitId: UUID,
    val perUnit: BigDecimal? = null,
    val step: String? = null,
    val unitsYielded: Int? = null,
) {
    /** Quanto vai numa unidade do produto intermediário, com a precisão cheia: só a saída arredonda. */
    fun consumed(): BigDecimal = unitsYielded?.let { BigDecimal.ONE.divide(it.toBigDecimal(), MathContext.DECIMAL128) }
        ?: checkNotNull(perUnit) { "Insumo sem quantidade por unidade" }

    /** Quantidade por unidade ou rendimento, um dos dois. [line] é o nome da linha nas recusas. */
    internal fun validate(line: String) {
        ensure((perUnit == null) != (unitsYielded == null)) { "$line: informe a quantidade por unidade ou o rendimento" }
        ensure(perUnit?.fitsMaterialLedger() != false) {
            "$line: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais"
        }
        ensure(unitsYielded.fitsCycle()) { "$line: o rendimento vai de 1 a ${SheetLimits.PER_CYCLE} unidades" }
    }
}

/**
 * Ficha do produto intermediário: os insumos por unidade e as etapas que a fábrica faz para produzi-lo, com os minutos por unidade em cada
 * uma. O produto intermediário é feito de matérias-primas e de outros produtos intermediários, em quantos níveis forem (ADR 0027), e tem ao menos uma
 * etapa.
 */
data class IntermediateProductSheet(
    val materials: List<IntermediateProductMaterial>,
    val steps: List<RouteStep>,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    fun references(): Set<UUID> = materials.flatMap { listOf(it.materialId, it.unitId) }.toSet()

    /** Minutos por unidade em cada etapa, na ordem do roteiro: o tempo antigo mais os parâmetros de tempo; sem eles, zero. */
    fun minutesPerUnit(): Map<String, BigDecimal> = steps.associate { it.name to (stageMinutes[it.name] ?: BigDecimal.ZERO) + it.minutes() }

    fun validate() {
        ensure(materials.isNotEmpty()) { "Inclua um insumo" }
        ensure(materials.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} insumos na ficha" }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Insumo repetido" }
        materials.forEachIndexed { index, line -> line.validate("Insumo ${index + 1}") }
        ensure(steps.size in 1..SheetLimits.STEPS) { "Inclua de 1 a ${SheetLimits.STEPS} etapas" }
        requireRoute("Produto intermediário", steps, stageMinutes)
        requireNoStepMaterial("Produto intermediário", steps, "use o insumo com Consumido em")
        materials.forEachIndexed { index, line ->
            ensure(line.step == null || steps.any { it.name == line.step }) {
                "Insumo ${index + 1}: em Consumido em, escolha uma etapa do roteiro"
            }
        }
    }
}

typealias IntermediateProductDraft = ItemDraft<IntermediateProductSheet>

/** Só o material classificado como produto intermediário tem ficha de produto intermediário; para os demais cadastros, e sem cadastro, ela não existe. */
fun Item?.asIntermediateProduct(): Item = this?.takeIf { it.kind == Kind.MATERIAL && it.value.isIntermediateProduct == true }
    ?: notFound("Cadastro ausente: produto intermediário")

/** Cópia imutável da ficha publicada do produto intermediário, com os cadastros vigentes na publicação (ADR 0004). */
data class IntermediateProductSnapshot(
    val intermediateProduct: Item,
    val sheet: IntermediateProductSheet,
    val materials: List<MaterialNames>,
) {
    /**
     * A ficha como a OS de produto intermediário a lê, na [version] publicada, sem produto de mentira. Uma peça só, com o
     * nome do produto intermediário, 1 por unidade e as etapas dele, sem peça cadastrada, com cada matéria-prima baixada na etapa marcada
     * nela ou, sem marca, na primeira; as matérias-primas e os minutos por unidade; e o próprio produto intermediário como saída, na unidade dele ([unitCode], a de
     * agora: a unidade de um material com estoque não muda).
     */
    fun production(version: Int, unitCode: String): ProductionSheet {
        val (code, name) = intermediateProduct.value.code to intermediateProduct.value.name
        val requirements = sheet.materials.zip(materials) { line, names ->
            val perUnit = Quantity.of(line.consumed().setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP))
            val cuts = listOfNotNull(line.unitsYielded?.let { PublishedCut(1, it) })
            val loose = if (cuts.isEmpty()) perUnit else Quantity.ZERO
            PublishedRequirement(line.materialId, names.material.value.name, line.unitId, names.unit.value.code, perUnit, cuts, loose)
        }
        return ProductionSheet(
            PublishedProduct(intermediateProduct.id, code, name, version, unitCode),
            listOf(PublishedPiece(name, 1, sheet.steps, inputs = inputs())),
            requirements,
            sheet.minutesPerUnit().mapValues { Quantity.of(it.value) },
            PublishedOutput(
                intermediateProduct.id,
                code,
                name,
                checkNotNull(intermediateProduct.value.unitId) {
                    "Produto intermediário sem unidade"
                },
                unitCode,
            ),
        )
    }

    /** Os minutos por unidade de cada etapa, na única peça da OS do produto intermediário (ADR 0021). */
    fun stepMinutes(): Map<StepTarget, BigDecimal> {
        val perUnit = sheet.minutesPerUnit()
        return sheet.steps.withIndex().associate { (index, step) -> StepTarget.Piece(0, index) to perUnit.getValue(step.name) }
    }

    private fun inputs() = sheet.materials.map {
        PublishedInput(it.materialId, it.step ?: sheet.steps.first().name, it.perUnit?.let(Quantity::of), it.unitsYielded)
    }

    companion object {
        /**
         * Valida a ficha contra os cadastros já lidos ([found]) e monta a cópia. Peça e produto não são insumo, nem o próprio
         * produto intermediário; o ciclo por outras fichas é conferido ao publicar ([Composition.requireAcyclic]).
         */
        fun of(intermediateProduct: Item, sheet: IntermediateProductSheet, found: Map<UUID, Item>): IntermediateProductSnapshot {
            sheet.validate()
            ensure(sheet.materials.none { it.materialId == intermediateProduct.id }) { SELF_CONSUMING }
            val materials = sheet.materials.mapIndexed { index, line ->
                MaterialNames.of("Insumo ${index + 1}", line.materialId, line.unitId) { id, kind ->
                    CatalogRules.pick(found, id, kind)
                }
            }
            return IntermediateProductSnapshot(intermediateProduct.usable(), sheet, materials)
        }
    }
}
