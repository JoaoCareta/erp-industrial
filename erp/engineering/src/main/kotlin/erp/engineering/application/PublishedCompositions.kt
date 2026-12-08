package erp.engineering.application

import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.engineering.domain.SubproductSnapshot
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import org.springframework.stereotype.Service
import java.util.UUID

/** A composição publicada para Custos: a última ficha de cada subproduto, com os nomes e as unidades da publicação. */
@Service
class PublishedCompositions(private val subproducts: SubproductSheetRepository, private val sheets: SubproductSheetService) :
    CompositionCatalog {
    override fun compositions(group: GroupId, items: Set<UUID>): Map<UUID, ItemComposition> =
        subproducts.latest(group, items).associate { it.product to it.snapshot.composition(it.product, it.version) }

    override fun draft(group: GroupId, item: UUID, draft: UUID): ItemComposition =
        sheets.draftSnapshot(group, item, draft).composition(item, null)

    private fun SubproductSnapshot.composition(item: UUID, version: Int?): ItemComposition {
        val inputs = sheet.materials.zip(materials) { line, names ->
            val material = names.material.value
            CompositionInput(line.materialId, material.code, material.name, line.unitId, names.unit.value.code, Quantity.of(line.perUnit))
        }
        return ItemComposition(item, version, inputs, sheet.minutesPerUnit().mapValues { Quantity.of(it.value) })
    }
}
