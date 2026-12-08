package erp.engineering.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.Quantity
import java.util.UUID

/** Linguagem publicada de Engenharia: versões imutáveis das fichas e referências de material para os demais contextos. */
data class PublishedProduct(val productId: UUID, val code: String, val name: String, val version: Int, val outputUnitCode: String? = null)

data class PublishedPiece(val name: String, val perKit: Int, val steps: List<String>, val partId: UUID? = null)

data class PublishedRequirement(val materialId: UUID, val name: String, val unitId: UUID, val unitCode: String, val perKit: Quantity)

data class PublishedOutput(
    val materialId: UUID,
    val materialCode: String,
    val materialName: String,
    val unitId: UUID,
    val unitCode: String,
)

/** Linhas de uma ficha técnica (peças e materiais somados), publicadas para quem filtra por peças. */
const val SHEET_LINES = 200

data class ProductionSheet(
    val product: PublishedProduct,
    val pieces: List<PublishedPiece>,
    val materials: List<PublishedRequirement>,
    val stageMinutes: Map<String, Quantity>,
    val output: PublishedOutput? = null,
) {
    /** Etapas do roteiro sem repetição, na ordem em que aparecem nas peças. */
    fun steps(): List<String> = pieces.flatMap { it.steps }.distinct()
}

/** Material e unidade de referência que o Estoque usa para abrir e movimentar contas. */
data class MaterialReference(val id: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String)

/** Uma versão publicada da ficha de um produto. */
data class SheetVersion(val productId: UUID, val version: Int)

/** Leitura das publicações imutáveis, inclusive os nomes e as unidades vigentes em cada versão. */
interface ProductionCatalog {
    fun products(group: GroupId): List<PublishedProduct>

    fun sheet(group: GroupId, product: UUID, version: Int): ProductionSheet

    /** As versões das fichas de kit (sem saída intermediária), lidas de uma vez para comparar alternativas de montagem. */
    fun kitSheets(group: GroupId): List<ProductionSheet>

    /** Só as [versions] pedidas, de uma vez; a que não existe no grupo fica de fora. */
    fun sheets(group: GroupId, versions: Set<SheetVersion>): List<ProductionSheet>
}

/**
 * Insumo da ficha publicada de um item, por unidade dele, na unidade do cadastro do insumo, com os nomes da publicação: a
 * matéria-prima do subproduto ou, na peça, a matéria-prima ou o subproduto (a placa do corte vem como a fração cheia de uma peça).
 */
data class CompositionInput(
    val materialId: UUID,
    val code: String,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perUnit: Quantity,
)

/** A ficha de um item: as matérias-primas e os minutos em cada etapa, tudo por unidade do item; [version] nula no rascunho. */
data class ItemComposition(val itemId: UUID, val version: Int?, val inputs: List<CompositionInput>, val stageMinutes: Map<String, Quantity>)

/** Composição publicada dos itens que outro contexto custeia: a ficha do subproduto (Fase 2) e a da peça (Fase 3). */
interface CompositionCatalog {
    /** A última versão publicada da ficha de cada um dos [items], lidos em lotes; o que não tem ficha publicada fica de fora. */
    fun compositions(group: GroupId, items: Set<UUID>): Map<UUID, ItemComposition>

    /** O rascunho salvo [draft] de [item], conferido com os cadastros de agora, para ver o custo antes de publicar. */
    fun draft(group: GroupId, item: UUID, draft: UUID): ItemComposition
}

/** Identificação de um material ou produto nas classificações do Estoque. */
data class StockItemReference(val id: UUID, val code: String, val name: String)

/** Insumo distinto da ficha vigente de [parent], com a saída intermediária dessa ficha quando existe. */
data class StockMaterialUse(val input: StockItemReference, val parent: StockItemReference, val output: StockItemReference?)

/** Foto de um material ou produto como URL de dados; nula quando o item não tem foto. */
data class ItemPhoto(val dataUrl: String?)

/** Materiais ativos do grupo na unidade de medida de referência e as relações entre fichas que o Estoque exibe. */
interface StockCatalog {
    fun list(group: GroupId): List<MaterialReference>

    /** Os materiais ativos com algum dos [names]; o banco compara sem caixa, e quem pergunta confere o nome exato. */
    fun named(group: GroupId, names: Collection<String>): List<MaterialReference>

    fun find(group: GroupId, id: UUID): MaterialReference?

    /** Na transação de recebimento, conserva a unidade e o estado do cadastro até o commit. */
    fun lockForReceipt(group: GroupId, id: UUID): MaterialReference?

    /** Materiais classificados como subproduto ou já publicados como saída de alguma ficha. */
    fun subproducts(group: GroupId): Set<UUID>

    /** Insumos das fichas vigentes dos produtos ativos ou, com [product], só daquele produto, ativo ou não. */
    fun materialUses(group: GroupId, product: UUID? = null): List<StockMaterialUse>

    /** Produtos que podem ter estoque de kits, mais os que já têm conta em [accounts]. */
    fun finishedProducts(group: GroupId, accounts: Set<UUID>, product: UUID? = null): List<StockItemReference>

    /** Peças ativas do grupo, mais as de [accounts], ativas ou não. */
    fun parts(group: GroupId, accounts: Set<UUID>): List<StockItemReference>

    /** Foto de um material ou produto do grupo. Falha com "Item de estoque ausente" para outros cadastros. */
    fun photo(group: GroupId, item: UUID): ItemPhoto
}

/** Cadastro resumido de produto ou peça para os contextos que só precisam identificar o item. */
data class CatalogEntry(val id: UUID, val code: String, val name: String)

/** Consulta de cadastros do grupo, ativos ou não. Um item ausente falha com "Cadastro ausente". */
interface CatalogLookup {
    fun products(group: GroupId): List<CatalogEntry>

    fun product(group: GroupId, id: UUID): CatalogEntry

    fun part(group: GroupId, id: UUID): CatalogEntry
}

/** Implementado pelo Estoque: o material já abriu conta de estoque em alguma fábrica, e a unidade dela fica fixa. */
fun interface StockedMaterials {
    fun stocked(material: UUID): Boolean
}
