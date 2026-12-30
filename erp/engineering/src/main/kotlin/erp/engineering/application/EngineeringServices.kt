package erp.engineering.application

import erp.access.api.AccountName
import erp.access.api.AccountNames
import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.CatalogEntry
import erp.engineering.api.CatalogLookup
import erp.engineering.api.ItemPhoto
import erp.engineering.api.MaterialReference
import erp.engineering.api.PricedMaterials
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedBundleLine
import erp.engineering.api.PublishedOutput
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.PublishedRequirement
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockCatalog
import erp.engineering.api.StockItemReference
import erp.engineering.api.StockMaterialUse
import erp.engineering.api.StockedMaterials
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Removal
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Onde a unidade de um material já está gravada: na conta de estoque, na ficha publicada ou no preço de Compras. */
@Component
class MaterialUse(private val stock: StockedMaterials, private val sheets: CompositionReads, private val prices: PricedMaterials) {
    fun stocked(material: UUID) = stock.stocked(material)

    /** Citado em ficha publicada, dono de uma (o produto intermediário) ou com preço digitado. */
    fun used(group: GroupId, material: UUID) = sheets.published(group, material) || prices.priced(material)
}

/** Cadastros do grupo: categorias, unidades, matérias-primas, produtos e peças. */
@Service
class CatalogService(
    private val items: CatalogRepository,
    private val photos: ItemPhotoRepository,
    private val use: MaterialUse,
    private val sheets: SheetRepository,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
    private val removals: SheetRemovalRepository,
) : CatalogLookup {
    fun list(group: GroupId, kind: Kind) = items.list(group, kind)

    override fun products(group: GroupId) = list(group, Kind.PRODUCT).map { it.entry() }

    override fun product(group: GroupId, id: UUID) = get(group, id, Kind.PRODUCT).entry()

    override fun part(group: GroupId, id: UUID) = get(group, id, Kind.PART).entry()

    private fun Item.entry() = CatalogEntry(id, value.code, value.name)

    fun get(group: GroupId, id: UUID, kind: Kind): Item = items.find(group, id, kind) ?: CatalogRules.missing(kind)

    /** Os itens do grupo entre [ids] numa leitura, por id, para conferir com [CatalogRules.pick]. */
    fun found(group: GroupId, ids: Collection<UUID>): Map<UUID, Item> =
        if (ids.isEmpty()) emptyMap() else items.found(group, ids).associateBy { it.id }

    /** Os cadastros que uma ficha cita, com as categorias dos materiais entre eles, numa leitura só. */
    fun cited(group: GroupId, ids: Set<UUID>): Map<UUID, Item> = items.cited(group, ids).associateBy { it.id }

    /**
     * Sem [photo], a foto gravada não muda; com `dataUrl` nulo, ela é removida. Atômico: o item fica travado antes de
     * conferir o uso, e a entrada e o preço travam o mesmo item antes de ler a unidade: nenhum dos dois entra com a antiga
     * enquanto a nova é gravada. A trava do catálogo do grupo vem antes, como na publicação: o cadastro não muda enquanto uma
     * ficha que o cita é publicada. A edição que repete o que já está gravado devolve o cadastro sem gravar nem avisar,
     * com qualquer [revision]; as demais, sobre outra que a gravada, são recusadas (ADR 0043).
     */
    @Transactional
    fun save(group: GroupId, kind: Kind, input: ItemInput, existing: UUID?, photo: ItemPhoto? = null, revision: Int? = null): Item {
        sheets.lockCatalog(group)
        val current = locked(group, existing, kind)
        val content = content(kind, photo)
        photos.repeated(group, current, input, photo, content)?.let { return it }
        CatalogRules.requireCurrent(current, revision)
        val references = found(group, listOfNotNull(input.categoryId, input.unitId))
        CatalogRules.validate(kind, input) { id, type -> CatalogRules.pick(references, id, type) }
        CatalogRules.requireUnitKept(kind, current, input, use::stocked) { use.used(group, it) }
        CatalogRules.requireBundleKept(kind, current, input) { sheets.nextVersion(it) > 1 }
        val saved = get(group, write(group, existing, kind, CatalogRules.normalized(input)), kind)
        if (photo != null) photos.replace(saved.id, content)
        events.publishEvent(CatalogChanged(group))
        return saved
    }

    private fun locked(group: GroupId, id: UUID?, kind: Kind): Item? = id?.let { items.lock(group, it, kind) ?: CatalogRules.missing(kind) }

    /** A foto enviada, já conferida e decodificada; sem `dataUrl`, nenhuma. */
    private fun content(kind: Kind, photo: ItemPhoto?): PhotoContent? = photo?.let {
        CatalogRules.requirePhotoAllowed(kind)
        it.dataUrl?.let(PhotoContent::decode)
    }

    private fun write(group: GroupId, existing: UUID?, kind: Kind, item: ItemInput): UUID {
        if (existing != null) {
            CatalogRules.requireUniqueCode(items.update(group, existing, kind, item))
            return existing
        }
        return UUID.randomUUID().also { CatalogRules.requireUniqueCode(items.insert(group, it, kind, item)) }
    }

    /**
     * Exclusão definitiva de um cadastro sem uso (veja [CatalogRules.requireRemovable]), com as versões e os rascunhos dele.
     * Atômica: a trava do catálogo do grupo, a mesma da publicação, vem antes de ler as fichas; a das versões vem antes da do
     * item, na ordem em que a criação da OS toca as duas, e a do item barra conta de estoque aberta no meio.
     */
    @Transactional
    fun remove(group: GroupId, plant: PlantId, kind: Kind, id: UUID, actor: Actor) {
        sheets.lockCatalog(group)
        removals.lockAll(id)
        val item = items.lock(group, id, kind) ?: CatalogRules.missing(kind)
        CatalogRules.requireRemovable(item, sheets.mentions(group, id))
        CatalogRules.requireDeleted(item, removals.removeAll(id, actor) && items.delete(group, id, kind))
        audit.record(actor, AuditedOperation.CATALOG_REMOVE, "$plant/catalog/$kind/$id", "${item.value.code} · ${item.value.name}")
        events.publishEvent(CatalogChanged(group))
    }

    /** Foto de um material ou produto do tipo [kind]. */
    fun photo(group: GroupId, item: UUID, kind: Kind): ItemPhoto = photoOrNull(group, item, kind) ?: notFound("Cadastro ausente")

    /** Foto de um material ou produto, restrita a [kind] quando informado; nula para outro cadastro. */
    fun photoOrNull(group: GroupId, item: UUID, kind: Kind? = null): ItemPhoto? =
        photos.find(group, item, kind)?.let { ItemPhoto(it.content?.dataUrl()) }
}

/** O cadastro gravado, quando a edição o repete: o reenvio depois de uma resposta perdida (ADR 0043). */
private fun ItemPhotoRepository.repeated(
    group: GroupId,
    current: Item?,
    input: ItemInput,
    photo: ItemPhoto?,
    content: PhotoContent?,
): Item? = current?.takeIf { CatalogRules.unchanged(it, input) && keeps(group, it, photo, content) }

/** Sem [photo], a gravada não muda; com ela, vale a comparação com o [content] já codificado de novo. */
private fun ItemPhotoRepository.keeps(group: GroupId, item: Item, photo: ItemPhoto?, content: PhotoContent?) =
    photo == null || CatalogRules.samePhoto(find(group, item.id, item.kind)?.content, content)

data class PublishedVersion(val record: PublicationRecord<*>, val actor: Shown?)

/** Versão com o nome exibido do autor, que só aparece para quem vê `engineering.data.people`. */
fun AccountNames.published(scope: RecordScope, record: PublicationRecord<*>): PublishedVersion {
    val author = record.author.takeIf { scope.allowsField(Permission.ENGINEERING_PEOPLE) }
    return PublishedVersion(record, author?.display(find(scope.group, author.issuer, author.subject)))
}

/**
 * Nome exibido do autor: o nome gravado na publicação ou, nas antigas, o assunto do token; a conta removida, o nome dela.
 * A marca de removida é escrita pelo adaptador web.
 */
fun PublicationAuthor.display(account: AccountName?): Shown {
    val removed = account?.takeIf { it.removed }
    return Shown.Account(listOfNotNull(snapshot, removed?.name, subject).first(), removed != null)
}

/** As fichas publicadas para a OS: as dos produtos e, sem produto de mentira, as dos produtos intermediários (composição, 6.1). */
@Service
class PublishedSheets(
    private val sheets: SheetRepository,
    private val intermediateProducts: IntermediateProductSheetRepository,
    private val catalog: CatalogService,
    private val removals: SheetRemovalRepository,
) : ProductionCatalog {
    override fun products(group: GroupId): List<PublishedProduct> =
        (sheets.publishedProducts(group) + intermediateProducts.publishedIntermediateProducts(group)).map {
            PublishedProduct(it.productId, it.code, it.name, it.version, it.outputUnit)
        }

    override fun sheet(group: GroupId, product: UUID, version: Int): ProductionSheet =
        sheets.publication(group, product, version)?.snapshot?.published(product, version) ?: intermediateProduct(group, product, version)

    override fun lockSheet(group: GroupId, product: UUID, version: Int): ProductionSheet {
        removals.share(product, version)
        Removal.requireCurrent(version, removals.removed(group, product, version))
        return sheet(group, product, version)
    }

    /** A unidade do produto intermediário é a de agora: a de um material com estoque não muda (auditoria 2.15). */
    private fun intermediateProduct(group: GroupId, product: UUID, version: Int): ProductionSheet {
        val snapshot = intermediateProducts.publication(group, product, version)?.snapshot ?: notFound("Ficha publicada ausente")
        val unit = checkNotNull(snapshot.intermediateProduct.value.unitId) { "Produto intermediário sem unidade" }
        return snapshot.production(version, catalog.get(group, unit, Kind.UNIT).value.code)
    }

    override fun kitSheets(group: GroupId): List<ProductionSheet> =
        sheets.kitPublications(group).map { it.snapshot.published(it.product, it.version) }

    override fun sheets(group: GroupId, versions: Set<SheetVersion>): List<ProductionSheet> =
        sheets.publications(group, versions).map { it.snapshot.published(it.product, it.version) }

    /** Na peça pela ficha dela, o roteiro, os materiais e os minutos saem da ficha congelada na versão (composição, 4.2). */
    private fun PublicationSnapshot.published(productId: UUID, version: Int): ProductionSheet {
        val pieces = sheet.pieces.zip(parts) { line, part ->
            PublishedPiece(part.value.name, line.quantity, steps(line), line.partId, inputs(line))
        }
        val requirements = kitMaterials().map { line ->
            val (material, unit) = line.names
            PublishedRequirement(
                material.id,
                material.value.name,
                unit.id,
                unit.value.code,
                Quantity.of(line.ledger()),
                line.cuts,
                Quantity.of(line.looseLedger()),
            )
        }
        val published = output?.let { PublishedOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }
        val header = PublishedProduct(productId, product.value.code, product.value.name, version, output?.unitCode)
        return ProductionSheet(
            header,
            pieces,
            requirements,
            stageMinutes().mapValues {
                Quantity.of(it.value)
            },
            published,
            sheet.productSteps,
            sheet.bundleLines.zip(bundled) { line, item ->
                PublishedBundleLine(line.productId, item.value.code, item.value.name, line.quantity)
            },
            sheet.materialTotals().associate { it.materialId to Quantity.of(it.quantity) },
        )
    }
}

@Service
class MaterialReferences(private val materials: MaterialReferenceRepository, private val catalog: CatalogService) : StockCatalog {
    override fun list(group: GroupId): List<MaterialReference> = materials.active(group)

    override fun find(group: GroupId, id: UUID): MaterialReference? = materials.active(group, id)

    override fun lockForReceipt(group: GroupId, id: UUID): MaterialReference? = materials.lockActive(group, id)

    override fun units(group: GroupId, materials: Set<UUID>): Map<UUID, UUID> =
        catalog.found(group, materials).values.mapNotNull { item -> item.value.unitId?.let { item.id to it } }.toMap()

    /** Uma saída publicada continua sendo produto intermediário mesmo se a ficha produtora mudar de destino. */
    override fun intermediateProducts(group: GroupId): Set<UUID> = materials.intermediateProducts(group)

    override fun materialUses(group: GroupId, product: UUID?): List<StockMaterialUse> = materials.materialUses(group, product)

    /**
     * Um produto ativo pode abrir estoque de kits sem ficha. A conta local conserva o histórico
     * de acabados quando o produto é desativado ou a ficha passa a produzir um intermediário.
     */
    override fun finishedProducts(group: GroupId, accounts: Set<UUID>, product: UUID?): List<StockItemReference> =
        materials.finishedCandidates(group, product).filter { (item, eligible) -> eligible || item.id in accounts }.map { it.first }

    override fun parts(group: GroupId, accounts: Set<UUID>): List<StockItemReference> =
        materials.partCandidates(group).filter { (item, active) -> active || item.id in accounts }.map { it.first }

    override fun photo(group: GroupId, item: UUID): ItemPhoto = catalog.photoOrNull(group, item) ?: notFound("Item de estoque ausente")
}
