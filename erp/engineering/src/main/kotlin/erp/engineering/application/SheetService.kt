package erp.engineering.application

import erp.access.api.AccountNames
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Draft
import erp.engineering.domain.Kind
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Removal
import erp.engineering.domain.Routing
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Rascunhos e publicações de fichas técnicas. Uma publicação é imutável e recebe a próxima versão do produto. */
@Service
class SheetService(
    private val sheets: SheetRepository,
    private val catalog: CatalogService,
    private val accounts: AccountNames,
    private val composition: SheetComposition,
    private val events: ApplicationEventPublisher,
    private val partSheets: PartSheetRepository,
    private val sectors: PlantSectors,
) {
    private fun snapshot(group: GroupId, product: UUID, sheet: Sheet): PublicationSnapshot {
        val found = catalog.cited(group, sheet.references() + product)
        val snapshot = PublicationSnapshot.of(CatalogRules.pick(found, product, Kind.PRODUCT), sheet) { id, kind ->
            CatalogRules.pick(found, id, kind)
        }
        val latest = sheets.latest(group, snapshot.bundled.map { it.id })
        snapshot.requireFinished(latest.filter { it.snapshot.output != null }.map { it.product }.toSet())
        return snapshot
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

    /** Criar e editar tomam primeiro a trava do catálogo, a mesma de excluir um cadastro: o que a ficha cita não sai no meio. */
    @Transactional
    fun create(group: GroupId, product: UUID, sheet: Sheet): Draft {
        sheets.lockCatalog(group)
        snapshot(group, product, sheet)
        return newDraft(sheet).also { sheets.insertDraft(it, product) }
    }

    @Transactional
    fun edit(group: GroupId, product: UUID, id: UUID, revision: Int, sheet: Sheet): Draft {
        sheets.lockCatalog(group)
        catalog.get(group, product, Kind.PRODUCT)
        val current = lockDraft(product, id)
        val next = current.edit(revision, sheets.publishedVersion(id) != null, sheet)
        snapshot(group, product, sheet)
        sheets.updateDraft(next)
        return next
    }

    /** Rascunho em aberto mais recente do produto, para a tela retomar a edição depois de recarregar (C11). */
    fun openDraft(group: GroupId, product: UUID): OpenDraft<Draft> {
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
    fun publish(group: GroupId, product: UUID, id: UUID, revision: Int, actor: Actor, plant: PlantId, authorName: String? = null): Int {
        sheets.lockCatalog(group)
        catalog.get(group, product, Kind.PRODUCT)
        val draft = lockDraft(product, id)
        draft.requireRevision(revision)
        sheets.publishedVersion(id)?.let { return it }
        draft.sheet.requireSectors(Routing.knownSector(sectors.sectors(plant)))
        val snapshot = frozen(group, snapshot(group, product, draft.sheet))
        snapshot.requireProductSheets(sheets.latest(group, snapshot.bundled.map { it.id }).map { it.product }.toSet())
        composition.require(group, product, snapshot)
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
        return kit.kitPreview(pending)
    }

    fun versions(group: GroupId, product: UUID) = sheets.versions(group, product)

    fun version(group: GroupId, product: UUID, version: Int): PublicationRecord<PublicationSnapshot> =
        sheets.publication(group, product, version) ?: notFound("Versão publicada ausente")

    /** A versão para consultar na Engenharia; a excluída, guardada para as OS, é recusada. */
    fun publishedVersion(scope: RecordScope, product: UUID, version: Int): PublishedVersion {
        val record = version(scope.group, product, version)
        Removal.requireCurrent(version, version !in versions(scope.group, product))
        return accounts.published(scope, record)
    }
}

/**
 * O calculado do kit da cópia: os materiais com as seis casas que a OS reservaria e os minutos por etapa; [pending] são as
 * peças fora da conta. Na versão publicada, o mesmo que o rascunho mostrava, com as fichas das peças dela e nenhuma pendente.
 */
fun PublicationSnapshot.kitPreview(pending: List<String> = emptyList()): KitPreview {
    val materials = kitMaterials().map { line ->
        val (material, unit) = line.names
        PreviewMaterial(material.id, material.value.code, material.value.name, unit.value.code, Quantity.of(line.ledger()))
    }
    return KitPreview(materials, stageMinutes().mapValues { Quantity.of(it.value) }, pending)
}

/** Material do kit na prévia do rascunho, com a quantidade por kit que a OS reservaria (seis casas). */
data class PreviewMaterial(val materialId: UUID, val code: String, val name: String, val unitCode: String, val perKit: Quantity)

/** O calculado do kit do rascunho (composição, 4.8); [pending] são as peças ainda sem ficha publicada, fora da conta. */
data class KitPreview(val materials: List<PreviewMaterial>, val stageMinutes: Map<String, Quantity>, val pending: List<String>)
