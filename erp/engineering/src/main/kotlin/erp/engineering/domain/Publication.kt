package erp.engineering.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.minutes
import java.math.BigDecimal
import java.util.UUID

/** Nomes vigentes de uma linha de material no momento da publicação. */
data class MaterialNames(val material: Item, val unit: Item, val category: Item)

/** Destino da produção copiado do cadastro, com código e unidade vigentes na publicação. */
data class OutputMaterial(val materialId: UUID, val materialCode: String, val materialName: String, val unitId: UUID, val unitCode: String)

/**
 * Cópia imutável de uma ficha publicada, com os cadastros vigentes naquele momento.
 * Uma OS fixa esta cópia; mudanças posteriores no cadastro não alteram versões já publicadas.
 */
data class PublicationSnapshot(
    val product: Item,
    val sheet: Sheet,
    val parts: List<Item>,
    val materials: List<MaterialNames>,
    val output: OutputMaterial? = null,
) {
    /** Minutos por kit somados por etapa entre todas as peças do roteiro, mais as etapas do produto. */
    fun stageMinutes(): Map<String, BigDecimal> {
        val minutes = mutableMapOf<String, BigDecimal>()
        sheet.pieces.forEach { piece -> piece.minutesPerKit().forEach { (step, time) -> minutes.merge(step, time, BigDecimal::add) } }
        sheet.productSteps.forEach { step -> minutes.merge(step.name, step.minutes(), BigDecimal::add) }
        return minutes
    }

    companion object {
        /** Valida a ficha contra os cadastros ativos e monta a cópia que será publicada. */
        fun of(product: Item, sheet: Sheet, lookup: (UUID, Kind) -> Item): PublicationSnapshot {
            sheet.validate()
            val parts = sheet.pieces.map { lookup(it.partId, Kind.PART).usable() }
            val materials = sheet.materialTotals().mapIndexed { index, line ->
                val material = lookup(line.materialId, Kind.MATERIAL).usable()
                ensure(material.value.unitId == line.unitId) { "Material ${index + 1}: confira a unidade" }
                val unit = lookup(line.unitId, Kind.UNIT).usable()
                MaterialNames(material, unit, lookup(checkNotNull(material.value.categoryId), Kind.CATEGORY))
            }
            val productItem = product.usable()
            val output = sheet.output?.let { target ->
                val material = lookup(target.materialId, Kind.MATERIAL).usable()
                ensure(material.value.unitId == target.unitId) { "Confira a unidade de estoque do intermediário" }
                val unit = lookup(target.unitId, Kind.UNIT).usable()
                OutputMaterial(material.id, material.value.code, material.value.name, unit.id, unit.value.code)
            }
            return PublicationSnapshot(productItem, sheet, parts, materials, output)
        }
    }
}
