package erp.engineering.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.SectorParameter
import java.util.UUID

/** Linguagem publicada de Engenharia: versões imutáveis das fichas e referências de material para os demais contextos. */
data class PublishedProduct(val productId: UUID, val code: String, val name: String, val version: Int, val outputUnitCode: String? = null)

/**
 * Insumo da peça para a baixa automática (composição, 7.1): sai na etapa [step] ("Consumido em"), [perPiece] por peça ou, com
 * rendimento, cada unidade rende [piecesPerPlate] peças. Ele sai por ciclo inteiro de [platesPerCut] unidades ou, sem ciclo (a
 * matéria-prima do produto intermediário), na fração exata. Os nomes vêm da placa do corte a laser, o primeiro caso, e estão gravados nas OS.
 */
data class PublishedInput(
    val materialId: UUID,
    val step: String,
    val perPiece: Quantity? = null,
    val piecesPerPlate: Int? = null,
    val platesPerCut: Int? = null,
)

/** Peça do roteiro; [inputs] são os insumos da ficha dela, vazios no formato antigo (a linha com roteiro próprio). */
data class PublishedPiece(
    val name: String,
    val perKit: Int,
    val steps: List<RouteStep>,
    val partId: UUID? = null,
    val inputs: List<PublishedInput> = emptyList(),
)

/**
 * O insumo com rendimento de uma peça (composição, decisão 2; ADR 0022): a peça entra [piecesPerKit] vezes no kit,
 * cada unidade rende [piecesPerPlate] peças e cada ciclo leva [platesPerCut] unidades inteiras; sem ciclo, a fração exata.
 */
data class PublishedCut(val piecesPerKit: Int, val piecesPerPlate: Int, val platesPerCut: Int? = null)

/**
 * Material da ficha por kit, com as seis casas do estoque. Quando ele tem rendimento em alguma peça, [cuts]
 * traz cada uma, e [loosePerKit] é só o resto (o item direto, o insumo com quantidade por peça), que segue a fração.
 */
data class PublishedRequirement(
    val materialId: UUID,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perKit: Quantity,
    val cuts: List<PublishedCut> = emptyList(),
    val loosePerKit: Quantity = perKit,
)

data class PublishedOutput(
    val materialId: UUID,
    val materialCode: String,
    val materialName: String,
    val unitId: UUID,
    val unitCode: String,
)

/** Linhas de uma ficha técnica (peças e materiais somados), publicadas para quem filtra por peças. */
const val SHEET_LINES = 200

/** Produto acabado da ficha do kit (ADR 0028): [perBundle] unidades dele em cada unidade do kit. */
data class PublishedBundleLine(val productId: UUID, val code: String, val name: String, val perBundle: Int)

data class ProductionSheet(
    val product: PublishedProduct,
    val pieces: List<PublishedPiece>,
    val materials: List<PublishedRequirement>,
    val stageMinutes: Map<String, Quantity>,
    val output: PublishedOutput? = null,
    val productSteps: List<RouteStep> = emptyList(),
    /** Os produtos da ficha do kit; vazia na ficha de produto e na de produto intermediário. */
    val bundleLines: List<PublishedBundleLine> = emptyList(),
    /** O que um kit leva de cada material direto (lista da ficha e etapas), sem os insumos das peças, que vêm das fichas delas. */
    val direct: Map<UUID, Quantity> = emptyMap(),
) {
    /** Nomes das etapas sem repetição: as das peças, na ordem em que aparecem, e depois as do roteiro do produto. */
    fun steps(): List<String> = (pieces.flatMap { it.steps } + productSteps).map { it.name }.distinct()
}

/**
 * Setor da fábrica que a Engenharia oferece como responsável por uma etapa do roteiro; [parameters] são os
 * campos que o cartão da etapa desse setor mostra.
 */
data class RouteSector(val id: String, val name: String, val parameters: List<SectorParameter> = emptyList())

/** Material e unidade de referência que o Estoque usa para abrir e movimentar contas. */
data class MaterialReference(val id: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String)

/** Uma versão publicada da ficha de um produto. */
data class SheetVersion(val productId: UUID, val version: Int)

/** Leitura das publicações imutáveis, inclusive os nomes e as unidades vigentes em cada versão. */
interface ProductionCatalog {
    /** As versões que a Engenharia oferece; a excluída (ADR 0020) fica de fora. */
    fun products(group: GroupId): List<PublishedProduct>

    /** A ficha da versão, mesmo excluída: as OS criadas com ela continuam. */
    fun sheet(group: GroupId, product: UUID, version: Int): ProductionSheet

    /** Como [sheet], para uma OS nova: recusa a versão excluída e a trava contra a exclusão até o fim da transação. */
    fun lockSheet(group: GroupId, product: UUID, version: Int): ProductionSheet

    /** As versões das fichas de kit (sem saída intermediária), lidas de uma vez para comparar alternativas de montagem. */
    fun kitSheets(group: GroupId): List<ProductionSheet>

    /** Só as [versions] pedidas, de uma vez; a que não existe no grupo fica de fora. */
    fun sheets(group: GroupId, versions: Set<SheetVersion>): List<ProductionSheet>
}

/**
 * Insumo da ficha publicada de um item, por unidade dele, na unidade do cadastro do insumo, com os nomes da publicação: a
 * matéria-prima ou o produto intermediário que entra no produto intermediário ou na peça (o rendimento vem como a fração cheia de uma peça).
 * No kit, a peça pela ficha dela também é uma linha, sem unidade ([unitId] e [unitCode] nulos), pela quantidade por kit.
 */
data class CompositionInput(
    val materialId: UUID,
    val code: String,
    val name: String,
    val unitId: UUID?,
    val unitCode: String?,
    val perUnit: Quantity,
)

/**
 * A ficha de um item: os insumos e os minutos em cada etapa, tudo por unidade do item; [version] nula no rascunho. No
 * kit feito de peças, [parts] traz a ficha de cada peça congelada na versão do produto, e a linha dela em [inputs] não tem unidade.
 * No kit de produtos (ADR 0028), [products] traz cada produto pela última ficha publicada dele.
 */
data class ItemComposition(
    val itemId: UUID,
    val version: Int?,
    val inputs: List<CompositionInput>,
    val stageMinutes: Map<String, Quantity>,
    val parts: List<ItemComposition> = emptyList(),
    val products: List<BundledComposition> = emptyList(),
)

/**
 * Produto da ficha do kit (ADR 0028): a linha, sem unidade, com a quantidade por unidade do kit, e a última ficha publicada dele,
 * nula no produto sem ficha.
 */
data class BundledComposition(val line: CompositionInput, val sheet: ItemComposition?)

/** Composição dos itens que outro contexto custeia: o produto intermediário (Fase 2), a peça (Fase 3) e o kit feito de peças (Fase 4). */
interface CompositionCatalog {
    /** A última versão publicada da ficha de cada produto intermediário e de cada peça entre [items], em lotes; o resto fica de fora. */
    fun compositions(group: GroupId, items: Set<UUID>): Map<UUID, ItemComposition>

    /**
     * A última versão publicada da ficha de cada produto intermediário entre [items] e de cada produto intermediário que elas levam, direta ou
     * indiretamente (ADR 0027), para o custo subir nível a nível; o resto fica de fora.
     */
    fun nested(group: GroupId, items: Set<UUID>): List<ItemComposition>

    /**
     * A ficha de [item] para o custo dele: a última versão publicada ou, com [draft], o rascunho salvo, conferido com os
     * cadastros de agora. O produto vem pelas peças e pelos itens diretos, com a ficha de cada peça congelada ([kit]).
     */
    fun composition(group: GroupId, item: UUID, draft: UUID?): ItemComposition

    /** A versão [version] da ficha do produto [product], com a ficha de cada peça congelada nela, para a simulação do kit. */
    fun kit(group: GroupId, product: UUID, version: Int): ItemComposition

    /**
     * O nome de cada etapa das fichas vigentes do grupo, uma vez: a última versão de cada kit, de cada peça e de cada
     * produto intermediário, para o R$/hora de cada uma, também a da ficha que nenhum kit usa.
     */
    fun stages(group: GroupId): List<String>
}

/** Identificação de um material ou produto nas classificações do Estoque. */
data class StockItemReference(val id: UUID, val code: String, val name: String)

/** A ficha que usa um material: a do produto intermediário, a da peça ou a do produto (composição, 4.9). */
enum class SheetKind(override val key: String) : Keyed {
    INTERMEDIATE_PRODUCT("intermediateProduct"),
    PART("part"),
    PRODUCT("product"),

    /** A ficha do kit de produtos (ADR 0028). */
    BUNDLE("bundle"),
    ;

    override fun toString() = key
}

/**
 * Insumo distinto da ficha vigente de [parent], do tipo [sheet], com a saída dessa ficha quando existe: a do produto que produz
 * um intermediário ou, na ficha do produto intermediário, o próprio produto intermediário. No produto, os insumos das peças congeladas na versão
 * contam como insumos dele.
 */
data class StockMaterialUse(
    val input: StockItemReference,
    val parent: StockItemReference,
    val output: StockItemReference?,
    val sheet: SheetKind,
)

/** Foto de um material ou produto como URL de dados; nula quando o item não tem foto. */
data class ItemPhoto(val dataUrl: String?)

/** Materiais ativos do grupo na unidade de medida de referência e as relações entre fichas que o Estoque exibe. */
interface StockCatalog {
    fun list(group: GroupId): List<MaterialReference>

    fun find(group: GroupId, id: UUID): MaterialReference?

    /** Na transação que grava na unidade do material (a entrada ou o preço), conserva a unidade e o estado do cadastro até o commit. */
    fun lockForReceipt(group: GroupId, id: UUID): MaterialReference?

    /** A unidade de referência de cada um dos [materials] do grupo, ativo ou não. */
    fun units(group: GroupId, materials: Set<UUID>): Map<UUID, UUID>

    /** Materiais classificados como produto intermediário ou já publicados como saída de alguma ficha. */
    fun intermediateProducts(group: GroupId): Set<UUID>

    /**
     * Insumos das fichas vigentes dos produtos intermediários, das peças e dos produtos ativos ou, com [product], só daquele produto, ativo
     * ou não (composição, 4.9).
     */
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

/**
 * Implementado por Compras: o material tem preço digitado em alguma fábrica, por unidade dele, e a unidade fica fixa. A compra não
 * entra aqui: ela abre a conta de estoque ([StockedMaterials]).
 */
fun interface PricedMaterials {
    fun priced(material: UUID): Boolean
}
