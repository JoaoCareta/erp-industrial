package erp.engineering.application

import erp.engineering.api.MaterialReference
import erp.engineering.domain.Draft
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import java.time.LocalDateTime
import java.util.UUID

interface CatalogRepository {
    fun list(group: GroupId, kind: Kind): List<Item>

    fun find(group: GroupId, id: UUID, kind: Kind): Item?

    fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput)

    fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput)
}

data class StoredPublication(val product: UUID, val version: Int, val snapshot: PublicationSnapshot)

data class PublicationRecord(val snapshot: PublicationSnapshot, val version: Int, val publishedAt: LocalDateTime, val actor: String)

interface SheetRepository {
    fun insertDraft(draft: Draft, product: UUID)

    fun lockDraft(product: UUID, id: UUID): Draft?

    fun updateDraft(draft: Draft)

    fun publishedVersion(draft: UUID): Int?

    /** Serializa a numeração de versões do produto. */
    fun lockProduct(product: UUID)

    fun nextVersion(product: UUID): Int

    fun publish(product: UUID, version: Int, draft: UUID, actor: String, snapshot: PublicationSnapshot)

    fun versions(group: GroupId, product: UUID): List<Int>

    fun publication(group: GroupId, product: UUID, version: Int): PublicationRecord?

    fun publications(group: GroupId): List<StoredPublication>

    fun publishedProducts(group: GroupId): List<PublishedProductRow>
}

data class PublishedProductRow(val productId: UUID, val version: Int, val code: String, val name: String, val outputUnit: String?)

interface MaterialReferenceRepository {
    fun active(group: GroupId): List<MaterialReference>

    fun active(group: GroupId, id: UUID): MaterialReference?

    fun lockActive(group: GroupId, id: UUID): MaterialReference?
}

/** Rascunho criado a partir de uma ficha já validada. */
fun newDraft(sheet: Sheet) = Draft(UUID.randomUUID(), 1, sheet)
