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
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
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
import erp.engineering.domain.Composition
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Cadastros do grupo: categorias, unidades, matérias-primas, produtos e peças. */
@Service
class CatalogService(
    private val items: CatalogRepository,
    private val photos: ItemPhotoRepository,
    private val stocked: StockedMaterials,
    private val sheets: SheetRepository,
    private val materials: MaterialReferenceRepository,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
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

    /** Os cadastros que uma ficha cita saem numa leitura, e as categorias dos materiais entre eles, noutra. */
    fun cited(group: GroupId, ids: Set<UUID>): Map<UUID, Item> {
        val cited = found(group, ids)
        return cited + found(group, cited.values.mapNotNull { it.value.categoryId }.toSet() - cited.keys)
    }

    /**
     * Sem [photo], a foto gravada não muda; com `dataUrl` nulo, ela é removida. Atômico: o item fica travado antes de
     * conferir o estoque, então nenhuma conta abre com a unidade antiga enquanto a nova é gravada. A trava do catálogo do
     * grupo vem antes, como na publicação: a matéria-prima não vira subproduto enquanto a ficha de um subproduto a publica.
     */
    @Transactional
    fun save(group: GroupId, kind: Kind, input: ItemInput, existing: UUID?, photo: ItemPhoto? = null): Item {
        sheets.lockCatalog(group)
        val current = locked(group, existing, kind)
        val content = content(kind, photo)
        val references = found(group, listOfNotNull(input.categoryId, input.unitId))
        CatalogRules.validate(kind, input) { id, type -> CatalogRules.pick(references, id, type) }
        CatalogRules.requireUnitKept(kind, current, input) { stocked.stocked(it) }
        CatalogRules.requireRawKept(current, input) { materials.inSubproductSheet(group, it) }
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
     * Exclusão definitiva de um cadastro sem uso (veja [CatalogRules.requireRemovable]). Atômica: a trava do catálogo
     * do grupo, a mesma da publicação, vem antes de ler as fichas, e a do item barra conta de estoque aberta no meio.
     */
    @Transactional
    fun remove(group: GroupId, plant: PlantId, kind: Kind, id: UUID, actor: Actor) {
        sheets.lockCatalog(group)
        val item = items.lock(group, id, kind) ?: CatalogRules.missing(kind)
        CatalogRules.requireRemovable(item, sheets.mentions(group, id))
        CatalogRules.requireDeleted(item, items.delete(group, id, kind))
        audit.record(actor, AuditedOperation.CATALOG_REMOVE, "$plant/catalog/$kind/$id", "${item.value.code} · ${item.value.name}")
        events.publishEvent(CatalogChanged(group))
    }

    /** Foto de um material ou produto do tipo [kind]. */
    fun photo(group: GroupId, item: UUID, kind: Kind): ItemPhoto = photoOrNull(group, item, kind) ?: notFound("Cadastro ausente")

    /** Foto de um material ou produto, restrita a [kind] quando informado; nula para outro cadastro. */
    fun photoOrNull(group: GroupId, item: UUID, kind: Kind? = null): ItemPhoto? =
        photos.find(group, item, kind)?.let { ItemPhoto(it.content?.dataUrl()) }
}

/** Rascunhos e publicações de fichas técnicas. Uma publicação é imutável e recebe a próxima versão do produto. */
@Service
class SheetService(
    private val sheets: SheetRepository,
    private val catalog: CatalogService,
    private val accounts: AccountNames,
    private val materials: MaterialReferenceRepository,
    private val events: ApplicationEventPublisher,
    private val partSheets: PartSheetRepository,
) {
    private fun snapshot(group: GroupId, product: UUID, sheet: Sheet): PublicationSnapshot {
        val found = catalog.cited(group, sheet.references() + product)
        return PublicationSnapshot.of(CatalogRules.pick(found, product, Kind.PRODUCT), sheet) { id, kind ->
            CatalogRules.pick(found, id, kind)
        }
    }

    /** A última ficha publicada de cada peça sem roteiro na linha, a congelar na versão (composição, 4.2). */
    private fun published(group: GroupId, snapshot: PublicationSnapshot): Map<UUID, PartVersion> {
        val parts = snapshot.sheet.pieces.filterNot(PieceLine::routed).map { it.partId }
        return partSheets.latest(group, parts).associate { it.product to PartVersion(it.version, it.snapshot) }
    }

    private fun frozen(group: GroupId, snapshot: PublicationSnapshot) = snapshot.freezing(published(group, snapshot))

    /** A cópia do rascunho salvo [id], conferida com os cadastros de hoje. */
    private fun saved(group: GroupId, product: UUID, id: UUID): PublicationSnapshot {
        catalog.get(group, product, Kind.PRODUCT)
        val draft = sheets.draft(product, id, lock = false) ?: notFound("Rascunho ausente")
        return snapshot(group, product, draft.sheet)
    }

    private fun lockDraft(product: UUID, id: UUID) = sheets.draft(product, id, lock = true) ?: notFound("Rascunho ausente")

    @Transactional
    fun create(group: GroupId, product: UUID, sheet: Sheet): Draft {
        snapshot(group, product, sheet)
        return newDraft(sheet).also { sheets.insertDraft(it, product) }
    }

    @Transactional
    fun edit(group: GroupId, product: UUID, id: UUID, revision: Int, sheet: Sheet): Draft {
        catalog.get(group, product, Kind.PRODUCT)
        val current = lockDraft(product, id)
        val next = current.edit(revision, sheets.publishedVersion(id) != null, sheet)
        snapshot(group, product, sheet)
        sheets.updateDraft(next)
        return next
    }

    /** Rascunho em aberto mais recente do produto, para a tela retomar a edição depois de recarregar (C11). */
    fun openDraft(group: GroupId, product: UUID): Draft? {
        catalog.get(group, product, Kind.PRODUCT)
        return sheets.openDraft(product)
    }

    /** Exclui um rascunho esquecido. A trava do rascunho vem antes da conferência: a publicação concorrente o referencia. */
    @Transactional
    fun removeDraft(group: GroupId, product: UUID, id: UUID, revision: Int) {
        catalog.get(group, product, Kind.PRODUCT)
        lockDraft(product, id).requireChangeable(revision, sheets.publishedVersion(id) != null)
        sheets.deleteDraft(id)
    }

    /**
     * Atômica no grupo: a trava do catálogo vem antes de qualquer leitura, então publicações do mesmo grupo correm uma
     * de cada vez. Isso serializa a numeração de versões e a conferência de ciclos entre fichas de produtos diferentes.
     */
    @Transactional
    fun publish(group: GroupId, product: UUID, id: UUID, revision: Int, actor: Actor, authorName: String? = null): Int {
        sheets.lockCatalog(group)
        catalog.get(group, product, Kind.PRODUCT)
        val draft = lockDraft(product, id)
        draft.requireRevision(revision)
        sheets.publishedVersion(id)?.let { return it }
        val snapshot = frozen(group, snapshot(group, product, draft.sheet))
        val uses = materials.materialUses(group, null).filter { it.parent.id != product }
            .mapNotNull { use -> use.output?.let { use.input.id to it.id } }
            .groupBy({ it.first }) { it.second }.mapValues { it.value.toSet() }
        Composition.requireAcyclic(draft.sheet, uses, snapshot.kitMaterials().map { it.names.material.id }.toSet())
        Composition.requireOutputNotRaw(draft.sheet) { materials.inSubproductSheet(group, it) }
        val version = sheets.nextVersion(product)
        sheets.publish(product, version, id, PublicationAuthor(actor.subject, actor.issuer, authorName), snapshot)
        events.publishEvent(CatalogChanged(group))
        return version
    }

    /**
     * A cópia que o rascunho salvo [id] publicaria agora, conferida com os cadastros de hoje e com a última ficha publicada de
     * cada peça, para o custo e o calculado do kit antes de publicar (composição, 4.4 e 4.8).
     */
    fun draftSnapshot(group: GroupId, product: UUID, id: UUID): PublicationSnapshot = frozen(group, saved(group, product, id))

    /**
     * O calculado do kit do rascunho salvo [id], para o editor (composição, 4.8): os materiais com as seis casas que a OS
     * reservaria e os minutos por etapa, com as peças que já têm ficha publicada; as demais vão pelo nome em `pending`.
     */
    fun preview(group: GroupId, product: UUID, id: UUID): KitPreview {
        val draft = saved(group, product, id)
        val (kit, pending) = draft.previewing(published(group, draft))
        val materials = kit.kitMaterials().map { line ->
            val (material, unit) = line.names
            PreviewMaterial(material.id, material.value.code, material.value.name, unit.value.code, Quantity.of(line.ledger()))
        }
        return KitPreview(materials, kit.stageMinutes().mapValues { Quantity.of(it.value) }, pending)
    }

    fun versions(group: GroupId, product: UUID) = sheets.versions(group, product)

    fun version(group: GroupId, product: UUID, version: Int): PublicationRecord<PublicationSnapshot> =
        sheets.publication(group, product, version) ?: notFound("Versão publicada ausente")

    fun publishedVersion(scope: RecordScope, product: UUID, version: Int): PublishedVersion =
        accounts.published(scope, version(scope.group, product, version))
}

data class PublishedVersion(val record: PublicationRecord<*>, val actor: Shown?)

/** Material do kit na prévia do rascunho, com a quantidade por kit que a OS reservaria (seis casas). */
data class PreviewMaterial(val materialId: UUID, val code: String, val name: String, val unitCode: String, val perKit: Quantity)

/** O calculado do kit do rascunho (composição, 4.8); [pending] são as peças ainda sem ficha publicada, fora da conta. */
data class KitPreview(val materials: List<PreviewMaterial>, val stageMinutes: Map<String, Quantity>, val pending: List<String>)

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

@Service
class PublishedSheets(private val sheets: SheetRepository) : ProductionCatalog {
    override fun products(group: GroupId): List<PublishedProduct> = sheets.publishedProducts(group).map {
        PublishedProduct(it.productId, it.code, it.name, it.version, it.outputUnit)
    }

    override fun sheet(group: GroupId, product: UUID, version: Int): ProductionSheet =
        sheets.publication(group, product, version)?.snapshot?.published(product, version) ?: notFound("Ficha publicada ausente")

    override fun kitSheets(group: GroupId): List<ProductionSheet> =
        sheets.kitPublications(group).map { it.snapshot.published(it.product, it.version) }

    override fun sheets(group: GroupId, versions: Set<SheetVersion>): List<ProductionSheet> =
        sheets.publications(group, versions).map { it.snapshot.published(it.product, it.version) }

    /** Na peça pela ficha dela, o roteiro, os materiais e os minutos saem da ficha congelada na versão (composição, 4.2). */
    private fun PublicationSnapshot.published(productId: UUID, version: Int): ProductionSheet {
        val pieces = sheet.pieces.zip(parts) { line, part -> PublishedPiece(part.value.name, line.quantity, steps(line), line.partId) }
        val requirements = kitMaterials().map { line ->
            val (material, unit) = line.names
            PublishedRequirement(material.id, material.value.name, unit.id, unit.value.code, Quantity.of(line.ledger()))
        }
        val published = output?.let { PublishedOutput(it.materialId, it.materialCode, it.materialName, it.unitId, it.unitCode) }
        val header = PublishedProduct(productId, product.value.code, product.value.name, version, output?.unitCode)
        return ProductionSheet(header, pieces, requirements, stageMinutes().mapValues { Quantity.of(it.value) }, published)
    }
}

@Service
class MaterialReferences(private val materials: MaterialReferenceRepository, private val catalog: CatalogService) : StockCatalog {
    override fun list(group: GroupId): List<MaterialReference> = materials.active(group)

    override fun named(group: GroupId, names: Collection<String>): List<MaterialReference> = materials.named(group, names)

    override fun find(group: GroupId, id: UUID): MaterialReference? = materials.active(group, id)

    override fun lockForReceipt(group: GroupId, id: UUID): MaterialReference? = materials.lockActive(group, id)

    /** Uma saída publicada continua sendo subproduto mesmo se a ficha produtora mudar de destino. */
    override fun subproducts(group: GroupId): Set<UUID> = materials.subproducts(group)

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
