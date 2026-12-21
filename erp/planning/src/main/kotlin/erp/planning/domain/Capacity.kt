package erp.planning.domain

import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.shared.kernel.Text
import erp.shared.kernel.notFound
import erp.stock.api.PartBalance
import java.util.UUID

data class PartCapacity(
    val partId: UUID,
    val name: String,
    val perKit: Int,
    val ready: Long,
    val reserved: Long,
    val free: Long,
    val kits: Long,
)

data class Capacity(val kits: Long, val parts: List<PartCapacity>)

/** Linha do roteiro com a peça cadastrada e quantas unidades entram em um kit. */
data class KitPart(val partId: UUID, val name: String, val perKit: Int)

/**
 * As linhas do roteiro de uma ficha de kit: toda linha aponta a peça cadastrada. A ficha do subproduto (composição, 6.1) tem uma
 * peça sem peça cadastrada e não monta kits.
 */
fun kitParts(pieces: List<PublishedPiece>): List<KitPart> =
    pieces.map { KitPart(it.partId ?: notFound("Ficha de produto ausente"), it.name, it.perKit) }

/** As fichas que montam kits: sem saída para o estoque de material (nem a do subproduto, nem a do produto antigo com destino). */
fun kitProducts(products: List<PublishedProduct>): List<PublishedProduct> = products.filter { it.outputUnitCode == null }

/** Versão que o Planejamento oferece: a [removed] já foi excluída na Engenharia e fica enquanto uma OS liberada a usa (ADR 0020). */
data class PlannedProduct(val productId: UUID, val code: String, val name: String, val version: Int, val removed: Boolean = false)

/**
 * As versões [published] que montam kits e as excluídas que as OS liberadas ([inUse]) ainda separam aqui; só o corpo destas é
 * lido ([read]).
 */
fun plannedProducts(
    published: List<PublishedProduct>,
    inUse: Set<SheetVersion>,
    read: (Set<SheetVersion>) -> List<ProductionSheet>,
): List<PlannedProduct> {
    val removed = inUse - published.mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
    val order = compareBy<PlannedProduct, String>(Text.ALPHABETICAL) { it.name }.thenBy { it.code }.thenBy { it.productId }
    fun planned(products: List<PublishedProduct>, removed: Boolean) =
        kitProducts(products).map { PlannedProduct(it.productId, it.code, it.name, it.version, removed) }
    return (planned(published, false) + planned(read(removed).map { it.product }, true))
        .sortedWith(order.thenByDescending { it.version })
}

/** Kits montáveis com o saldo livre: o menor quociente entre as peças do roteiro limita a montagem; o roteiro tem peça. */
fun capacity(parts: List<KitPart>, balances: Map<UUID, PartBalance>): Capacity {
    val rows = parts.map { piece ->
        val balance = balances[piece.partId] ?: PartBalance()
        PartCapacity(piece.partId, piece.name, piece.perKit, balance.physical, balance.reserved, balance.free, balance.free / piece.perKit)
    }
    return Capacity(rows.minOf { it.kits }, rows)
}
