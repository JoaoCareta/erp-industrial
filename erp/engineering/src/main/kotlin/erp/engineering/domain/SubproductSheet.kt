package erp.engineering.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.notFound
import java.math.BigDecimal
import java.util.UUID

/** Matéria-prima consumida por unidade do subproduto, na unidade de referência do cadastro dela. */
data class SubproductMaterial(val materialId: UUID, val unitId: UUID, val perUnit: BigDecimal)

/**
 * Ficha do subproduto: as matérias-primas por unidade e as etapas que a fábrica faz para produzi-lo, com os minutos por
 * unidade em cada uma. O subproduto é feito só de matéria-prima e tem ao menos uma etapa (decisão 3 da composição).
 */
data class SubproductSheet(
    val materials: List<SubproductMaterial>,
    val steps: List<String>,
    val stageMinutes: Map<String, BigDecimal> = emptyMap(),
) {
    fun references(): Set<UUID> = materials.flatMap { listOf(it.materialId, it.unitId) }.toSet()

    /** Minutos por unidade em cada etapa, na ordem do roteiro; a etapa sem tempo informado conta zero. */
    fun minutesPerUnit(): Map<String, BigDecimal> = steps.associateWith { stageMinutes[it] ?: BigDecimal.ZERO }

    fun validate() {
        ensure(materials.isNotEmpty()) { "Inclua uma matéria-prima" }
        ensure(materials.size <= SheetLimits.LINES) { "Use no máximo ${SheetLimits.LINES} matérias-primas na ficha" }
        ensure(materials.distinctBy { it.materialId }.size == materials.size) { "Matéria-prima repetida" }
        materials.forEachIndexed { index, line ->
            ensure(line.perUnit.fitsMaterialLedger()) {
                "Matéria-prima ${index + 1}: informe uma quantidade positiva com até 12 inteiros e seis casas decimais"
            }
        }
        ensure(steps.size in 1..SheetLimits.STEPS) { "Inclua de 1 a ${SheetLimits.STEPS} etapas" }
        requireRoute("Subproduto", steps, stageMinutes)
    }
}

/** Só o material classificado como subproduto tem ficha de subproduto; para os demais cadastros, e sem cadastro, ela não existe. */
fun Item?.asSubproduct(): Item =
    this?.takeIf { it.kind == Kind.MATERIAL && it.value.isSubproduct == true } ?: notFound("Cadastro ausente: subproduto")

/** Cópia imutável da ficha publicada do subproduto, com os cadastros vigentes na publicação (ADR 0004). */
data class SubproductSnapshot(val subproduct: Item, val sheet: SubproductSheet, val materials: List<MaterialNames>) {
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
                material.usable()
                ensure(material.value.unitId == line.unitId) { "Matéria-prima ${index + 1}: confira a unidade" }
                val unit = CatalogRules.pick(found, line.unitId, Kind.UNIT).usable()
                MaterialNames(material, unit, CatalogRules.pick(found, checkNotNull(material.value.categoryId), Kind.CATEGORY))
            }
            return SubproductSnapshot(subproduct.usable(), sheet, materials)
        }
    }
}
