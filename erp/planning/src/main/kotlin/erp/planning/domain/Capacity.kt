package erp.planning.domain

import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.shared.kernel.Text
import erp.shared.kernel.notFound
import erp.stock.api.KitBalance
import erp.stock.api.planning.PartBalance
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

/** [bundle]: a capacidade do kit de produtos (ADR 0028), em que as linhas são produtos acabados e contam unidades. */
data class Capacity(val kits: Long, val parts: List<PartCapacity>, val bundle: Boolean = false)

/** Linha do roteiro com a peça cadastrada e quantas unidades entram em um kit. */
data class KitPart(val partId: UUID, val name: String, val perKit: Int)

/**
 * As linhas do roteiro de uma ficha de kit: toda linha aponta a peça cadastrada. A ficha do produto intermediário tem uma
 * peça sem peça cadastrada e não monta kits.
 */
fun kitParts(pieces: List<PublishedPiece>): List<KitPart> =
    pieces.map { KitPart(it.partId ?: notFound("Ficha de produto ausente"), it.name, it.perKit) }

/** As fichas que montam kits: sem saída para o estoque de material (nem a do produto intermediário, nem a do produto antigo com destino). */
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

/**
 * O saldo de acabados de cada produto do kit de produtos (ADR 0028) como o de uma peça: o livre é o disponível, que já tira o
 * que as vendas reservam, as recontagens retêm e as separações de kit seguram.
 */
fun finishedBalances(balances: Map<UUID, KitBalance>): Map<UUID, PartBalance> =
    balances.mapValues { (_, balance) -> PartBalance(balance.physical, balance.physical - balance.available) }

/**
 * As linhas que a ficha monta: as peças cadastradas ([kitParts]) ou, na ficha do kit de produtos (ADR 0028), os produtos por
 * unidade do kit.
 */
fun ProductionSheet.kitLines(): List<KitPart> =
    bundleLines.map { KitPart(it.productId, it.name, it.perBundle) }.ifEmpty { kitParts(pieces) }

/**
 * Kits montáveis com o saldo livre: o menor quociente entre as peças do roteiro limita a montagem; o roteiro tem peça. Com o livre
 * negativo não se monta nenhum.
 */
fun capacity(parts: List<KitPart>, balances: Map<UUID, PartBalance>): Capacity {
    val rows = parts.map { piece ->
        val balance = balances[piece.partId] ?: PartBalance()
        val kits = maxOf(0L, balance.free) / piece.perKit
        PartCapacity(piece.partId, piece.name, piece.perKit, balance.physical, balance.reserved, balance.free, kits)
    }
    return Capacity(rows.minOf { it.kits }, rows)
}
