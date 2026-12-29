package erp.engineering.application

import erp.engineering.api.BundledComposition
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.engineering.api.ProductionCatalog
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.util.UUID

/**
 * A composição publicada para Custos: a última ficha de cada produto intermediário e de cada peça, com os nomes e as unidades da
 * publicação, por unidade do produto intermediário e por peça. O insumo com rendimento vira a fração de uma peça (1/33), cheia, para a conta.
 * O kit vem da versão do produto, com a ficha de cada peça congelada nela.
 */
@Service
class PublishedCompositions(
    private val intermediateProducts: IntermediateProductSheetRepository,
    private val parts: PartSheetRepository,
    private val intermediateProductSheets: IntermediateProductSheetService,
    private val partSheets: PartSheetService,
    private val kits: KitCompositions,
    private val catalog: CatalogService,
    private val sheets: ProductionCatalog,
) : CompositionCatalog {
    override fun compositions(group: GroupId, items: Set<UUID>): Map<UUID, ItemComposition> =
        intermediateProducts.latest(group, items).associate { it.product to it.snapshot.composition(it.product, it.version) } +
            parts.latest(group, items).associate { it.product to it.snapshot.composition(it.product, it.version) }

    override fun nested(group: GroupId, items: Set<UUID>): List<ItemComposition> =
        intermediateProducts.nested(group, items).map { it.snapshot.composition(it.product, it.version) }

    /**
     * Sem rascunho, a última ficha publicada do produto intermediário, da peça ou do produto. O rascunho do produto e o da peça são lidos
     * nas fichas deles; o de qualquer outro cadastro, na do produto intermediário, que recusa o que não é.
     */
    override fun composition(group: GroupId, item: UUID, draft: UUID?): ItemComposition =
        if (draft != null) drafted(group, item, draft) else compositions(group, setOf(item))[item] ?: kits.latest(group, item)

    private fun drafted(group: GroupId, item: UUID, draft: UUID): ItemComposition {
        val kind = catalog.found(group, setOf(item))[item]?.kind
        if (kind == Kind.PRODUCT) return kits.draft(group, item, draft)
        return if (kind == Kind.PART) {
            partSheets.draftSnapshot(group, item, draft).composition(item, null)
        } else {
            intermediateProductSheets.draftSnapshot(group, item, draft).composition(item, null)
        }
    }

    override fun kit(group: GroupId, product: UUID, version: Int): ItemComposition = kits.version(group, product, version)

    override fun stages(group: GroupId): List<String> {
        val kits = sheets.kitSheets(group).distinctBy { it.product.productId }.flatMap { it.steps() }
        val items =
            intermediateProducts.latest(group).flatMap { it.snapshot.sheet.steps } + parts.latest(group).flatMap { it.snapshot.sheet.steps }
        return (kits + items.map { it.name }).distinct()
    }
}

/** A composição do kit pela ficha do produto: a de uma versão, a da última publicada ou a do rascunho. */
@Component
class KitCompositions(private val products: SheetService, private val productSheets: SheetRepository) {
    fun version(group: GroupId, product: UUID, version: Int): ItemComposition =
        composed(group, products.version(group, product, version).snapshot, product, version)

    fun latest(group: GroupId, product: UUID): ItemComposition =
        version(group, product, products.versions(group, product).lastOrNull() ?: notFound("Ficha publicada ausente"))

    fun draft(group: GroupId, product: UUID, draft: UUID): ItemComposition =
        composed(group, products.draftSnapshot(group, product, draft), product, null)

    /**
     * O kit com cada produto dele (ADR 0028) pela última ficha publicada do produto, numa leitura; o produto sem ficha vai sem
     * ela, e o custo fica indeterminado.
     */
    private fun composed(group: GroupId, snapshot: PublicationSnapshot, item: UUID, version: Int?): ItemComposition {
        val latest = productSheets.latest(group, snapshot.bundled.map { it.id }).associateBy { it.product }
        val bundled = snapshot.sheet.bundleLines.zip(snapshot.bundled) { line, product ->
            val perUnit = Quantity.of(line.quantity.toBigDecimal())
            val sheet = latest[product.id]?.let { it.snapshot.kit(it.product, it.version) }
            BundledComposition(CompositionInput(product.id, product.value.code, product.value.name, null, null, perUnit), sheet)
        }
        return snapshot.kit(item, version).copy(products = bundled)
    }
}

/**
 * O kit pela versão: cada peça pela ficha dela é uma linha sem unidade, pela quantidade por kit, com a ficha congelada em
 * [ItemComposition.parts]; o consumo da ficha (itens diretos e materiais das etapas), pela quantidade por kit; os minutos,
 * os das linhas do formato antigo e os do roteiro do produto.
 */
private fun PublicationSnapshot.kit(item: UUID, version: Int?): ItemComposition {
    val perPart = sheet.pieces.zip(parts).filterNot { (line, _) -> line.routed() }.map { (line, part) ->
        CompositionInput(part.id, part.value.code, part.value.name, null, null, Quantity.of(line.quantity.toBigDecimal()))
    }
    val direct = sheet.materialTotals().zip(materials) { line, names -> input(names, line.materialId, line.unitId, line.quantity) }
    val minutes = stageMinutes(sheet.pieces.filter(PieceLine::routed)).mapValues { Quantity.of(it.value) }
    val frozen = partSheets.map { it.snapshot.composition(it.snapshot.part.id, it.version) }
    return ItemComposition(item, version, perPart + direct, minutes, frozen)
}

private fun IntermediateProductSnapshot.composition(item: UUID, version: Int?): ItemComposition {
    val inputs = sheet.materials.zip(materials) { line, names -> input(names, line.materialId, line.unitId, line.consumed()) }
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
