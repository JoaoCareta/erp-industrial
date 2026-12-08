package erp.engineering.application

import erp.access.api.AccountNames
import erp.access.api.RecordScope
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.engineering.domain.Item
import erp.engineering.domain.SubproductDraft
import erp.engineering.domain.SubproductSheet
import erp.engineering.domain.SubproductSnapshot
import erp.engineering.domain.asSubproduct
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Rascunhos e publicações da ficha do subproduto (composição, decisão 3), com a revisão e a numeração da ficha do produto.
 * Criar, editar e publicar tomam primeiro a trava do catálogo do grupo, a mesma de excluir um cadastro e de publicar a
 * ficha do produto: o insumo citado não sai do cadastro no meio, e nenhuma ficha do produto passa a produzir esse insumo.
 */
@Service
class SubproductSheetService(
    private val sheets: SheetRepository,
    private val subproducts: SubproductSheetRepository,
    private val catalog: CatalogService,
    private val materials: MaterialReferenceRepository,
    private val accounts: AccountNames,
    private val events: ApplicationEventPublisher,
) {
    private fun subproduct(group: GroupId, id: UUID): Item = catalog.found(group, setOf(id))[id].asSubproduct()

    private fun snapshot(group: GroupId, subproduct: UUID, sheet: SubproductSheet): SubproductSnapshot {
        val found = catalog.cited(group, sheet.references() + subproduct)
        return SubproductSnapshot.of(found[subproduct].asSubproduct(), sheet, found, materials.subproducts(group))
    }

    private fun lockDraft(subproduct: UUID, id: UUID) = subproducts.lockDraft(subproduct, id) ?: notFound("Rascunho ausente")

    @Transactional
    fun create(group: GroupId, subproduct: UUID, sheet: SubproductSheet): SubproductDraft {
        sheets.lockCatalog(group)
        snapshot(group, subproduct, sheet)
        return newDraft(sheet).also { subproducts.insertDraft(it, subproduct) }
    }

    @Transactional
    fun edit(group: GroupId, subproduct: UUID, id: UUID, revision: Int, sheet: SubproductSheet): SubproductDraft {
        sheets.lockCatalog(group)
        subproduct(group, subproduct)
        val next = lockDraft(subproduct, id).edit(revision, sheets.publishedVersion(id) != null, sheet)
        snapshot(group, subproduct, sheet)
        subproducts.updateDraft(next)
        return next
    }

    /** Rascunho em aberto mais recente do subproduto, para a tela retomar a edição. */
    fun openDraft(group: GroupId, subproduct: UUID): SubproductDraft? {
        subproduct(group, subproduct)
        return subproducts.openDraft(subproduct)
    }

    /** Publicar de novo o mesmo rascunho devolve a versão já gravada, como na ficha do produto. */
    @Transactional
    fun publish(group: GroupId, subproduct: UUID, id: UUID, revision: Int, actor: Actor, authorName: String? = null): Int {
        sheets.lockCatalog(group)
        subproduct(group, subproduct)
        val draft = lockDraft(subproduct, id)
        draft.requireRevision(revision)
        sheets.publishedVersion(id)?.let { return it }
        val snapshot = snapshot(group, subproduct, draft.sheet)
        val version = sheets.nextVersion(subproduct)
        subproducts.publish(subproduct, version, id, PublicationAuthor(actor.subject, actor.issuer, authorName), snapshot)
        events.publishEvent(CatalogChanged(group))
        return version
    }

    /** A cópia que o rascunho salvo [id] publicaria agora, conferida com os cadastros de hoje, para Custos antes de publicar. */
    fun draftSnapshot(group: GroupId, subproduct: UUID, id: UUID): SubproductSnapshot {
        subproduct(group, subproduct)
        val draft = subproducts.draft(subproduct, id) ?: notFound("Rascunho ausente")
        return snapshot(group, subproduct, draft.sheet)
    }

    fun versions(group: GroupId, subproduct: UUID) = subproducts.versions(group, subproduct)

    fun publishedVersion(scope: RecordScope, subproduct: UUID, version: Int): PublishedVersion =
        accounts.published(scope, subproducts.publication(scope.group, subproduct, version) ?: notFound("Versão publicada ausente"))
}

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
