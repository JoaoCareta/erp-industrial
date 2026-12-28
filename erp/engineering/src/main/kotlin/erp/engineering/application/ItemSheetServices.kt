package erp.engineering.application

import erp.access.api.AccountNames
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Item
import erp.engineering.domain.ItemDraft
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.Removal
import erp.engineering.domain.Routing
import erp.engineering.domain.asIntermediateProduct
import erp.engineering.domain.asPart
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Rascunhos e publicações da ficha de um cadastro que não é produto ([S], com a cópia publicada [P]), com a revisão e a
 * numeração da ficha do produto. Criar, editar e publicar tomam primeiro a trava do catálogo do grupo, a mesma de excluir
 * um cadastro e de publicar a ficha do produto: o insumo citado não sai do cadastro no meio. Os métodos são `open` para o
 * proxy do Spring alcançá-los nas subclasses. Publicar exige o setor de cada etapa na fábrica (decisão D3), como a ficha do
 * produto.
 */
abstract class ItemSheetService<S, P>(
    private val sheets: SheetRepository,
    private val drafts: ItemSheetRepository<S, P>,
    private val accounts: AccountNames,
    private val events: ApplicationEventPublisher,
    private val sectors: PlantSectors,
) {
    /** As etapas da ficha, para conferir o setor de cada uma ao publicar. */
    protected abstract fun steps(sheet: S): List<RouteStep>

    /** O cadastro dono da ficha; o de outro tipo, ou fora do grupo, está ausente. */
    protected abstract fun owner(group: GroupId, id: UUID): Item

    /** A cópia que [sheet] publicaria no cadastro [owner], conferida com os cadastros de hoje. */
    protected abstract fun snapshot(group: GroupId, owner: UUID, sheet: S): P

    /** A ficha [sheet] do cadastro [owner] entre as outras publicadas; a da peça não tem regra que dependa delas. */
    protected open fun requireComposable(group: GroupId, owner: UUID, sheet: S) = Unit

    private fun lockDraft(owner: UUID, id: UUID) = drafts.lockDraft(owner, id) ?: notFound("Rascunho ausente")

    @Transactional
    open fun create(group: GroupId, owner: UUID, sheet: S): ItemDraft<S> {
        sheets.lockCatalog(group)
        snapshot(group, owner, sheet)
        return ItemDraft(UUID.randomUUID(), 1, sheet).also { drafts.insertDraft(it, owner) }
    }

    @Transactional
    open fun edit(group: GroupId, owner: UUID, id: UUID, revision: Int, sheet: S): ItemDraft<S> {
        sheets.lockCatalog(group)
        owner(group, owner)
        val next = lockDraft(owner, id).edit(revision, sheets.publishedVersion(id) != null, sheet)
        snapshot(group, owner, sheet)
        drafts.updateDraft(next)
        return next
    }

    /** Rascunho em aberto mais recente do cadastro, para a tela retomar a edição. */
    open fun openDraft(group: GroupId, owner: UUID): OpenDraft<ItemDraft<S>> {
        owner(group, owner)
        return drafts.openDraft(owner)
    }

    /** Exclui um rascunho esquecido ou recusado na publicação, como na ficha do produto (achado 1 do manual). */
    @Transactional
    open fun removeDraft(group: GroupId, owner: UUID, id: UUID, revision: Int) {
        owner(group, owner)
        lockDraft(owner, id).requireChangeable(revision, sheets.publishedVersion(id) != null)
        sheets.deleteDraft(id)
    }

    /** Publicar de novo o mesmo rascunho devolve a versão já gravada, como na ficha do produto. */
    @Transactional
    open fun publish(group: GroupId, owner: UUID, id: UUID, revision: Int, actor: Actor, plant: PlantId, authorName: String? = null): Int {
        sheets.lockCatalog(group)
        owner(group, owner)
        val draft = lockDraft(owner, id)
        draft.requireRevision(revision)
        sheets.publishedVersion(id)?.let { return it }
        Routing.requireSectors(steps(draft.sheet), Routing.knownSector(sectors.sectors(plant)))
        val snapshot = snapshot(group, owner, draft.sheet)
        requireComposable(group, owner, draft.sheet)
        val version = sheets.nextVersion(owner)
        drafts.publish(owner, version, id, PublicationAuthor(actor.subject, actor.issuer, authorName), snapshot)
        events.publishEvent(CatalogChanged(group))
        return version
    }

    /** A cópia que o rascunho salvo [id] publicaria agora, conferida com os cadastros de hoje, para Custos antes de publicar. */
    open fun draftSnapshot(group: GroupId, owner: UUID, id: UUID): P {
        owner(group, owner)
        val draft = drafts.draft(owner, id) ?: notFound("Rascunho ausente")
        return snapshot(group, owner, draft.sheet)
    }

    open fun versions(group: GroupId, owner: UUID) = drafts.versions(group, owner)

    /** A versão para consultar na Engenharia; a excluída, guardada para as OS, é recusada. */
    open fun publishedVersion(scope: RecordScope, owner: UUID, version: Int): PublishedVersion {
        val record = drafts.publication(scope.group, owner, version) ?: notFound("Versão publicada ausente")
        Removal.requireCurrent(version, version !in versions(scope.group, owner))
        return accounts.published(scope, record)
    }
}

/** Ficha do produto intermediário: só o material classificado como produto intermediário, feito de matérias-primas e de outros produtos intermediários (ADR 0027). */
@Service
class IntermediateProductSheetService(
    sheets: SheetRepository,
    intermediateProducts: IntermediateProductSheetRepository,
    private val catalog: CatalogService,
    private val composition: SheetComposition,
    accounts: AccountNames,
    events: ApplicationEventPublisher,
    sectors: PlantSectors,
) : ItemSheetService<IntermediateProductSheet, IntermediateProductSnapshot>(sheets, intermediateProducts, accounts, events, sectors) {
    override fun steps(sheet: IntermediateProductSheet) = sheet.steps

    override fun owner(group: GroupId, id: UUID): Item = catalog.found(group, setOf(id))[id].asIntermediateProduct()

    override fun snapshot(group: GroupId, owner: UUID, sheet: IntermediateProductSheet): IntermediateProductSnapshot {
        val found = catalog.cited(group, sheet.references() + owner)
        return IntermediateProductSnapshot.of(found[owner].asIntermediateProduct(), sheet, found)
    }

    override fun requireComposable(group: GroupId, owner: UUID, sheet: IntermediateProductSheet) = composition.require(group, owner, sheet)
}

/** Ficha da peça (composição, decisão 1): só o cadastro de peça, com matérias-primas e produtos intermediários como insumos. */
@Service
class PartSheetService(
    sheets: SheetRepository,
    parts: PartSheetRepository,
    private val catalog: CatalogService,
    accounts: AccountNames,
    events: ApplicationEventPublisher,
    sectors: PlantSectors,
) : ItemSheetService<PartSheet, PartSnapshot>(sheets, parts, accounts, events, sectors) {
    override fun steps(sheet: PartSheet) = sheet.steps

    override fun owner(group: GroupId, id: UUID): Item = catalog.found(group, setOf(id))[id].asPart()

    override fun snapshot(group: GroupId, owner: UUID, sheet: PartSheet): PartSnapshot {
        val found = catalog.cited(group, sheet.references() + owner)
        return PartSnapshot.of(found[owner].asPart(), sheet, found)
    }
}
