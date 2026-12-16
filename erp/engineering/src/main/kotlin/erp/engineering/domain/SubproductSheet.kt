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
import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.minutes
import erp.shared.kernel.notFound
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

/**
 * Matéria-prima do subproduto, na unidade de referência do cadastro dela: a quantidade por unidade do subproduto ou o
 * rendimento (1 GL rende [unitsYielded] = 270 placas). O rendimento não tem "sai de": a OS leva a fração exata, e não a
 * unidade inteira. [step] é a etapa em que ela é consumida ("Consumido em", dia na fábrica, A2-25); sem ela, a primeira.
 */
data class SubproductMaterial(
    val materialId: UUID,
    val unitId: UUID,
    val perUnit: BigDecimal? = null,
    val step: String? = null,
    val unitsYielded: Int? = null,
) {
    /** Quanto vai numa unidade do subproduto, com a precisão cheia: só a saída arredonda. */
    fun consumed(): BigDecimal = unitsYielded?.let { BigDecimal.ONE.divide(it.toBigDecimal(), MathContext.DECIMAL128) }
        ?: checkNotNull(perUnit) { "Matéria-prima sem quantidade por unidade" }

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
 * Ficha do subproduto: as matérias-primas por unidade e as etapas que a fábrica faz para produzi-lo, com os minutos por
 * unidade em cada uma. O subproduto é feito só de matéria-prima e tem ao menos uma etapa (decisão 3 da composição).
 */
data class SubproductSheet(
    val materials: List<SubproductMaterial>,
    val steps: List<RouteStep>,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    fun references(): Set<UUID> = materials.flatMap { listOf(it.materialId, it.unitId) }.toSet()

    /** Minutos por unidade em cada etapa, na ordem do roteiro: o tempo antigo mais os parâmetros de tempo; sem eles, zero. */
    fun minutesPerUnit(): Map<String, BigDecimal> = steps.associate { it.name to (stageMinutes[it.name] ?: BigDecimal.ZERO) + it.minutes() }

    fun validate() {
        ensure(materials.isNotEmpty()) { "Inclua uma matéria-prima" }
        ensure(materials.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} matérias-primas na ficha" }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Matéria-prima repetida" }
        materials.forEachIndexed { index, line -> line.validate("Matéria-prima ${index + 1}") }
        ensure(steps.size in 1..SheetLimits.STEPS) { "Inclua de 1 a ${SheetLimits.STEPS} etapas" }
        requireRoute("Subproduto", steps, stageMinutes)
        requireNoStepMaterial("Subproduto", steps, "use a matéria-prima da ficha")
        materials.forEachIndexed { index, line ->
            ensure(line.step == null || steps.any { it.name == line.step }) {
                "Matéria-prima ${index + 1}: em Consumido em, escolha uma etapa do roteiro"
            }
        }
    }
}

typealias SubproductDraft = ItemDraft<SubproductSheet>

/** Só o material classificado como subproduto tem ficha de subproduto; para os demais cadastros, e sem cadastro, ela não existe. */
fun Item?.asSubproduct(): Item =
    this?.takeIf { it.kind == Kind.MATERIAL && it.value.isSubproduct == true } ?: notFound("Cadastro ausente: subproduto")

/** Cópia imutável da ficha publicada do subproduto, com os cadastros vigentes na publicação (ADR 0004). */
data class SubproductSnapshot(val subproduct: Item, val sheet: SubproductSheet, val materials: List<MaterialNames>) {
    /**
     * Composição, 6.1: a ficha como a OS de subproduto a lê, na [version] publicada, sem produto de mentira. Uma peça só, com o
     * nome do subproduto, 1 por unidade e as etapas dele, sem peça cadastrada, com cada matéria-prima baixada na etapa marcada
     * nela ou, sem marca, na primeira (7.1; dia na fábrica, A2-25); as matérias-primas e os minutos por unidade; e o próprio subproduto como saída, na unidade dele ([unitCode], a de
     * agora: a unidade de um material com estoque não muda).
     */
    fun production(version: Int, unitCode: String): ProductionSheet {
        val (code, name) = subproduct.value.code to subproduct.value.name
        val requirements = sheet.materials.zip(materials) { line, names ->
            val perUnit = Quantity.of(line.consumed().setScale(Limits.LEDGER_SCALE, RoundingMode.HALF_UP))
            val cuts = listOfNotNull(line.unitsYielded?.let { PublishedCut(1, it) })
            val loose = if (cuts.isEmpty()) perUnit else Quantity.ZERO
            PublishedRequirement(line.materialId, names.material.value.name, line.unitId, names.unit.value.code, perUnit, cuts, loose)
        }
        return ProductionSheet(
            PublishedProduct(subproduct.id, code, name, version, unitCode),
            listOf(PublishedPiece(name, 1, sheet.steps, inputs = inputs())),
            requirements,
            sheet.minutesPerUnit().mapValues { Quantity.of(it.value) },
            PublishedOutput(subproduct.id, code, name, checkNotNull(subproduct.value.unitId) { "Subproduto sem unidade" }, unitCode),
        )
    }

    /** Os minutos por unidade de cada etapa, na única peça da OS do subproduto (ADR 0021). */
    fun stepMinutes(): List<List<BigDecimal>> {
        val perUnit = sheet.minutesPerUnit()
        return listOf(sheet.steps.map { perUnit.getValue(it.name) })
    }

    private fun inputs() = sheet.materials.map {
        PublishedInput(it.materialId, it.step ?: sheet.steps.first().name, it.perUnit?.let(Quantity::of), it.unitsYielded)
    }

    companion object {
        /**
         * Valida a ficha contra os cadastros já lidos ([found]) e monta a cópia. [subproducts] são os materiais classificados
         * como subproduto ou publicados como saída de uma ficha: nenhum deles entra, porque não há subproduto de subproduto.
         */
        fun of(subproduct: Item, sheet: SubproductSheet, found: Map<UUID, Item>, subproducts: Set<UUID>): SubproductSnapshot {
            sheet.validate()
            val materials = sheet.materials.mapIndexed { index, line ->
                val material = found[line.materialId] ?: CatalogRules.missing(Kind.MATERIAL)
                ensure(material.kind == Kind.MATERIAL && material.id !in subproducts) { "O subproduto é feito só de matéria-prima" }
                MaterialNames.of("Matéria-prima ${index + 1}", line.materialId, line.unitId) { id, kind ->
                    CatalogRules.pick(found, id, kind)
                }
            }
            return SubproductSnapshot(subproduct.usable(), sheet, materials)
        }
    }
}
