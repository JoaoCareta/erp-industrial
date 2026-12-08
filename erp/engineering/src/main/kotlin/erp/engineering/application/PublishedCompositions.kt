package erp.engineering.application

import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.SubproductSnapshot
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.util.UUID

/**
 * A composição publicada para Custos: a última ficha de cada subproduto e de cada peça, com os nomes e as unidades da
 * publicação, por unidade do subproduto e por peça. A placa do corte vira a fração de uma peça (1/33), cheia, para a conta.
 */
@Service
class PublishedCompositions(
    private val subproducts: SubproductSheetRepository,
    private val parts: PartSheetRepository,
    private val subproductSheets: SubproductSheetService,
    private val partSheets: PartSheetService,
    private val catalog: CatalogService,
) : CompositionCatalog {
    override fun compositions(group: GroupId, items: Set<UUID>): Map<UUID, ItemComposition> =
        subproducts.latest(group, items).associate { it.product to it.snapshot.composition(it.product, it.version) } +
            parts.latest(group, items).associate { it.product to it.snapshot.composition(it.product, it.version) }

    /** O rascunho da peça é lido na ficha da peça; o de qualquer outro cadastro, na do subproduto, que recusa o que não é. */
    override fun draft(group: GroupId, item: UUID, draft: UUID): ItemComposition =
        if (catalog.found(group, setOf(item))[item]?.kind == Kind.PART) {
            partSheets.draftSnapshot(group, item, draft).composition(item, null)
        } else {
            subproductSheets.draftSnapshot(group, item, draft).composition(item, null)
        }

    private fun SubproductSnapshot.composition(item: UUID, version: Int?): ItemComposition {
        val inputs = sheet.materials.zip(materials) { line, names -> input(names, line.materialId, line.unitId, line.perUnit) }
        return ItemComposition(item, version, inputs, sheet.minutesPerUnit().mapValues { Quantity.of(it.value) })
    }

    private fun PartSnapshot.composition(item: UUID, version: Int?): ItemComposition {
        val inputs = sheet.inputs.zip(materials) { line, names ->
            input(names, line.materialId, line.unitId, sheet.consumed(line, BigDecimal.ONE))
        }
        return ItemComposition(item, version, inputs, sheet.minutesPerPiece().mapValues { Quantity.of(it.value) })
    }

    private fun input(names: MaterialNames, material: UUID, unit: UUID, perUnit: BigDecimal) =
        CompositionInput(material, names.material.value.code, names.material.value.name, unit, names.unit.value.code, Quantity.of(perUnit))
}
