package erp.engineering.application

import erp.engineering.api.MaterialReference
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.engineering.api.StockMaterialUse
import erp.engineering.domain.Draft
import erp.engineering.domain.FrozenPart
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Item
import erp.engineering.domain.ItemDraft
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.PhotoContent
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

interface CatalogRepository {
    /** Como [find] e [lock], traz a revisão do cadastro; [found] e [cited], que vão para as fichas, não. */
    fun list(group: GroupId, kind: Kind): List<Item>

    fun find(group: GroupId, id: UUID, kind: Kind): Item?

    /** Os itens do grupo entre [ids], de qualquer tipo; o id que não existe no grupo fica de fora. */
    fun found(group: GroupId, ids: Collection<UUID>): List<Item>

    /** Como [found], com a categoria de cada item junto. */
    fun cited(group: GroupId, ids: Collection<UUID>): List<Item>

    /** Trava o item até o fim da transação; abrir uma conta de estoque espera (chave estrangeira para `item`). */
    fun lock(group: GroupId, id: UUID, kind: Kind): Item?

    /** Grava o item novo; `false`, sem gravar, quando o código já existe no grupo (`code_key`). */
    fun insert(group: GroupId, id: UUID, kind: Kind, input: ItemInput): Boolean

    /** Como [insert], para o item que já existe; avança a revisão. */
    fun update(group: GroupId, id: UUID, kind: Kind, input: ItemInput): Boolean

    /** Apaga o item e a foto; `false`, sem apagar nada, quando outro registro aponta para ele (chave estrangeira). */
    fun delete(group: GroupId, id: UUID, kind: Kind): Boolean
}

/** Publicação lida para outro contexto: o cadastro dono da ficha ([product]), a versão e a cópia publicada. */
data class StoredPublication<S>(val product: UUID, val version: Int, val snapshot: S)

/** Autoria gravada: o assunto do token, o emissor (ausente em publicações antigas) e o nome da pessoa na publicação. */
data class PublicationAuthor(val subject: String, val issuer: String?, val snapshot: String?)

/** [body] é o JSON gravado na publicação, exatamente como a release que publicou o escreveu. */
data class PublicationRecord<S>(
    val snapshot: S,
    val body: String,
    val version: Int,
    val publishedAt: LocalDateTime,
    val author: PublicationAuthor,
)

/**
 * O rascunho em aberto de uma ficha e quando foi gravado, para a tela dizer que a ficha aberta veio dele; sem rascunho em
 * aberto, os dois nulos.
 */
data class OpenDraft<D>(val draft: D? = null, val savedAt: Instant? = null)

interface SheetRepository {
    fun insertDraft(draft: Draft, product: UUID)

    /** O rascunho [id] do produto, publicado ou não; com [lock], travado até o fim da transação. */
    fun draft(product: UUID, id: UUID, lock: Boolean): Draft?

    fun updateDraft(draft: Draft)

    /** Rascunho ainda não publicado gravado por último no produto. */
    fun openDraft(product: UUID): OpenDraft<Draft>

    fun deleteDraft(id: UUID)

    fun publishedVersion(draft: UUID): Int?

    /**
     * Trava o catálogo do grupo até o fim da transação. Deve ser a primeira leitura da publicação: a fotografia do banco
     * começa depois da trava e enxerga tudo o que a publicação anterior gravou.
     */
    fun lockCatalog(group: GroupId)

    /** Algum rascunho ou versão publicada do grupo cita [item] no corpo gravado. */
    fun mentions(group: GroupId, item: UUID): Boolean

    fun nextVersion(product: UUID): Int

    fun publish(product: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: PublicationSnapshot)

    fun versions(group: GroupId, product: UUID): List<Int>

    fun publication(group: GroupId, product: UUID, version: Int): PublicationRecord<PublicationSnapshot>?

    /** Só as [versions] pedidas, das publicações do grupo. */
    fun publications(group: GroupId, versions: Collection<SheetVersion>): List<StoredPublication<PublicationSnapshot>>

    /** As publicações do grupo sem saída intermediária (as de kit); o banco filtra antes de o corpo ser lido. */
    fun kitPublications(group: GroupId): List<StoredPublication<PublicationSnapshot>>

    fun publishedProducts(group: GroupId): List<PublishedProductRow>
}

/** A última versão vigente da ficha de cada um dos [products] que tem ficha publicada (kit de produtos, ADR 0028). */
fun SheetRepository.latest(group: GroupId, products: Collection<UUID>): List<StoredPublication<PublicationSnapshot>> {
    val wanted = products.toSet()
    val versions = publishedProducts(group)
        .filter { it.productId in wanted }
        .groupBy { it.productId }
        .map { (product, rows) -> SheetVersion(product, rows.maxOf { it.version }) }
    return if (versions.isEmpty()) emptyList() else publications(group, versions)
}

/**
 * Ficha de um cadastro que não é produto (o produto intermediário [S] = `IntermediateProductSheet`, a peça [S] = `PartSheet`), nas mesmas
 * tabelas da ficha do produto: `draft` e `publication`, com `product_id` = o cadastro dono e `body.kind` dizendo o tipo.
 * A trava do catálogo, a versão seguinte e a publicação do rascunho vêm de [SheetRepository].
 */
interface ItemSheetRepository<S, P> {
    fun insertDraft(draft: ItemDraft<S>, owner: UUID)

    fun lockDraft(owner: UUID, id: UUID): ItemDraft<S>?

    /** O rascunho [id] do cadastro, sem trava, publicado ou não. */
    fun draft(owner: UUID, id: UUID): ItemDraft<S>?

    fun updateDraft(draft: ItemDraft<S>)

    fun openDraft(owner: UUID): OpenDraft<ItemDraft<S>>

    fun publish(owner: UUID, version: Int, draft: UUID, author: PublicationAuthor, snapshot: P)

    fun versions(group: GroupId, owner: UUID): List<Int>

    fun publication(group: GroupId, owner: UUID, version: Int): PublicationRecord<P>?

    /** Só as [versions] pedidas, em lotes de `IN_CHUNK`, também as excluídas; a que o grupo não tem fica de fora. */
    fun publications(group: GroupId, versions: Collection<SheetVersion>): List<StoredPublication<P>>

    /** A última versão publicada de cada um dos [owners] do grupo, em lotes de `IN_CHUNK`. */
    fun latest(group: GroupId, owners: Collection<UUID>): List<StoredPublication<P>>

    /** A última versão publicada de cada cadastro do grupo que tem ficha. */
    fun latest(group: GroupId): List<StoredPublication<P>>
}

interface IntermediateProductSheetRepository : ItemSheetRepository<IntermediateProductSheet, IntermediateProductSnapshot> {
    /** As versões publicadas das fichas de produto intermediário do grupo, com os nomes da publicação e a unidade de agora (composição, 6.1). */
    fun publishedIntermediateProducts(group: GroupId): List<PublishedProductRow>

    /** A última versão publicada de cada um dos [owners] e de cada produto intermediário que elas levam, em qualquer nível, uma vez cada. */
    fun nested(group: GroupId, owners: Collection<UUID>): List<StoredPublication<IntermediateProductSnapshot>>
}

typealias PartSheetRepository = ItemSheetRepository<PartSheet, PartSnapshot>

/**
 * As versões excluídas da ficha (ADR 0020), de produto, produto intermediário ou peça: as linhas de `removed_publication`. O corpo publicado
 * só sai do banco quando nenhuma OS aponta para ele.
 */
interface SheetRemovalRepository {
    /** As versões da ficha de [owner] que ainda valem, da menor para a maior. */
    fun current(owner: UUID): List<Int>

    /** A [version] da ficha de [owner], um cadastro do grupo, foi excluída. */
    fun removed(group: GroupId, owner: UUID, version: Int): Boolean

    /** Trava a versão contra a exclusão até o fim da transação, sem barrar outra leitura; a que não existe fica como está. */
    fun share(owner: UUID, version: Int)

    /** Trava a versão e devolve o rascunho que a originou; nulo se ela não existe. */
    fun lock(owner: UUID, version: Int): UUID?

    /** Exclui a versão; `true` quando a publicação e o [draft] dela saíram do banco, `false` quando uma OS os mantém. */
    fun remove(owner: UUID, version: Int, draft: UUID, actor: Actor): Boolean

    /** Trava todas as versões da ficha de [owner], excluídas ou não. */
    fun lockAll(owner: UUID)

    /** Apaga as versões e os rascunhos de [owner]; `false` quando uma OS usa alguma, e a transação tem de ser desfeita. */
    fun removeAll(owner: UUID, actor: Actor): Boolean
}

/** Leituras da composição pelas fichas das peças (composição, 4.5 e 4.7). */
interface CompositionReads {
    /** Os produtos ativos do grupo cuja última versão congela a ficha de [part], com a versão congelada, pelo código. */
    fun frozen(group: GroupId, part: UUID): List<FrozenPart>

    /** A última versão de cada produto ativo do grupo que tem alguma das [parts] numa linha, em lotes de `IN_CHUNK`. */
    fun citing(group: GroupId, parts: Collection<UUID>): List<SheetVersion>

    /** Alguma versão publicada do grupo, também a excluída que as OS seguem, é a ficha de [item] ou o cita no corpo gravado. */
    fun published(group: GroupId, item: UUID): Boolean
}

data class PublishedProductRow(val productId: UUID, val version: Int, val code: String, val name: String, val outputUnit: String?)

interface MaterialReferenceRepository {
    fun active(group: GroupId): List<MaterialReference>

    fun active(group: GroupId, id: UUID): MaterialReference?

    fun lockActive(group: GroupId, id: UUID): MaterialReference?

    fun intermediateProducts(group: GroupId): Set<UUID>

    /**
     * O que se faz de cada material: o material consumido e as saídas das fichas vigentes que o consomem, sem a de [except]. Conta
     * também a ficha do cadastro inativo e a do produto intermediário que voltou a matéria-prima, que podem voltar a valer.
     */
    fun feeds(group: GroupId, except: UUID): Map<UUID, Set<UUID>>

    fun materialUses(group: GroupId, product: UUID?): List<StockMaterialUse>

    /** Produtos do grupo (ou só [product]) e se ainda podem abrir estoque de kits: ativos e sem saída intermediária. */
    fun finishedCandidates(group: GroupId, product: UUID?): List<Pair<StockItemReference, Boolean>>

    /** Peças do grupo e se estão ativas. */
    fun partCandidates(group: GroupId): List<Pair<StockItemReference, Boolean>>
}

/** Item de estoque encontrado, com a foto se houver. */
data class StoredPhoto(val content: PhotoContent?)

interface ItemPhotoRepository {
    /** Grava ou, com [content] nulo, remove a foto. */
    fun replace(item: UUID, content: PhotoContent?)

    /** Material ou produto do grupo, restrito a [kind] quando informado; nulo para outros cadastros. */
    fun find(group: GroupId, item: UUID, kind: Kind?): StoredPhoto?
}

/** Rascunho criado a partir de uma ficha já validada. */
fun newDraft(sheet: Sheet) = Draft(UUID.randomUUID(), 1, sheet)
