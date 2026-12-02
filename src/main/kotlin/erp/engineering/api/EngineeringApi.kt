package erp.engineering.api

import erp.shared.kernel.GroupId
import java.math.BigDecimal
import java.util.UUID

/** Linguagem publicada de Engenharia: versões imutáveis das fichas e referências de material para os demais contextos. */
data class PublishedProduct(val productId: UUID, val code: String, val name: String, val version: Int, val outputUnitCode: String? = null)

data class PublishedPiece(val name: String, val perKit: Int, val steps: List<String>, val partId: UUID? = null)

data class PublishedRequirement(val materialId: UUID, val name: String, val unitId: UUID, val unitCode: String, val perKit: BigDecimal)

data class PublishedOutput(
    val materialId: UUID,
    val materialCode: String,
    val materialName: String,
    val unitId: UUID,
    val unitCode: String,
)

data class ProductionSheet(
    val product: PublishedProduct,
    val pieces: List<PublishedPiece>,
    val materials: List<PublishedRequirement>,
    val stageMinutes: Map<String, BigDecimal>,
    val output: PublishedOutput? = null,
)

/** Material e unidade de referência que o Estoque usa para abrir e movimentar contas. */
data class MaterialReference(val id: UUID, val code: String, val name: String, val unitId: UUID, val unitCode: String)

/** Leitura das publicações imutáveis, inclusive os nomes e as unidades vigentes em cada versão. */
interface ProductionCatalog {
    fun products(group: GroupId): List<PublishedProduct>

    fun sheet(group: GroupId, product: UUID, version: Int): ProductionSheet

    /** Todas as versões de todas as fichas do grupo, lidas de uma vez para comparar alternativas de montagem. */
    fun sheets(group: GroupId): List<ProductionSheet>
}

/** Materiais ativos do grupo na unidade de medida de referência. */
interface StockCatalog {
    fun list(group: GroupId): List<MaterialReference>

    fun find(group: GroupId, id: UUID): MaterialReference?

    /** Na transação de recebimento, conserva a unidade e o estado do cadastro até o commit. */
    fun lockForReceipt(group: GroupId, id: UUID): MaterialReference?
}

/** Cadastro resumido de produto ou peça para os contextos que só precisam identificar o item. */
data class CatalogEntry(val id: UUID, val code: String, val name: String)

/** Consulta de cadastros do grupo, ativos ou não. Um item ausente falha com "Cadastro ausente". */
interface CatalogLookup {
    fun products(group: GroupId): List<CatalogEntry>

    fun product(group: GroupId, id: UUID): CatalogEntry

    fun part(group: GroupId, id: UUID): CatalogEntry
}
