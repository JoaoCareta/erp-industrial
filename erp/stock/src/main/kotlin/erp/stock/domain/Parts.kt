package erp.stock.domain

import erp.engineering.api.CatalogEntry
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.engineering.api.StockItemReference
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.Text
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.OrderParts
import erp.stock.api.production.PartHolder
import java.util.UUID

/** O saldo de cada peça na fábrica, das leituras do roteiro, dos lançamentos manuais e das separações. */
object PartBalances {
    /**
     * Peças concluídas no roteiro ([completed]), mais os movimentos manuais ([manual]), menos o que as separações já
     * montaram ([used]); a reserva soma a manual, a das separações em aberto ([separating]) e as que as OS abertas guardam
     * ([held]), estas até o que a separação e a montagem deixaram no estoque ([PartBalance.unbacked]). As que o ajuste do estoque
     * tirou ([PartBalance.writtenOff]) seguem reservadas, e as livres ficam negativas: são o que falta às OS. O que falta conta zero.
     */
    fun of(completed: Long?, manual: PartBalance?, used: Long?, separating: Long?, held: Long = 0): PartBalance {
        val moved = manual ?: PartBalance()
        val physical = (completed ?: 0) + moved.physical - (used ?: 0)
        val reserved = moved.reserved + (separating ?: 0)
        val backed = minOf(held, maxOf(0, physical + moved.writtenOff - reserved))
        return PartBalance(physical, reserved + backed, held - backed)
    }

    /**
     * O saldo ([of]) de cada peça que aparece em alguma das leituras; com [parts], só o delas. As montadas pelos kits das OS
     * ([OrderParts.assembled]) saem como as das separações, e as que as OS abertas guardam ([OrderParts.held]) ficam
     * reservadas como as delas. As dos kits separados que o roteiro do produto tomou ([OrderParts.separated]) saem da
     * reserva das separações para as usadas.
     */
    fun all(
        completed: Map<UUID, OrderParts>,
        manual: Map<UUID, PartBalance>,
        separations: Map<UUID, AssemblyEffect>,
        parts: Set<UUID>?,
    ): Map<UUID, PartBalance> = (completed.keys + manual.keys + separations.keys).filter { parts == null || it in parts }
        .associateWith {
            val taken = completed[it]?.separated ?: 0
            val used = (separations[it]?.used ?: 0) + (completed[it]?.assembled ?: 0) + taken
            of(completed[it]?.completed, manual[it], used, (separations[it]?.reserved ?: 0) - taken, completed[it]?.held ?: 0)
                .copy(holders = completed[it]?.holders.orEmpty().associate { holder -> holder.number to holder.quantity })
        }
}

/** Das que cada OS guarda, as que seguem no estoque de saldo [balance], pelo número da OS; a que não tem nenhuma ali fica de fora. */
fun List<PartHolder>.inStock(balance: PartBalance): List<PartHolder> {
    val backed = balance.backed(sumOf { it.quantity })
    return map { it.copy(quantity = minOf(it.quantity, backed)) }.filter { it.quantity > 0 }.sortedBy { it.number }
}

/** Produto cuja ficha vigente usa a peça, com quantas entram num kit. */
data class PartUse(val productId: UUID, val productName: String, val perKit: Int)

/** Linha da aba Peças: o saldo e o custo médio são da pronta; [stages], as etapas em que a peça parou. */
data class PartStockRow(
    val partId: UUID,
    val code: String,
    val name: String,
    val physical: Long,
    val reserved: Long,
    val free: Long,
    val usedIn: List<PartUse>,
    val averageCost: Money?,
    val stages: List<PartStageRow>,
)

/**
 * Linhas da aba Peças: cada peça com o saldo pronto ([balances], zerado se ela não tem nenhum), as etapas ([staged]) e onde é
 * usada ([uses]), na ordem alfabética do português e, no empate, pelo id.
 */
fun partRows(
    parts: List<StockItemReference>,
    balances: Map<UUID, PartBalance>,
    uses: Map<UUID, List<PartUse>>,
    staged: StagedStock,
): List<PartStockRow> = parts.map {
    val balance = balances[it.id] ?: PartBalance()
    PartStockRow(
        it.id, it.code, it.name, balance.physical, balance.reserved, balance.free, uses[it.id].orEmpty(),
        staged.average(it.id, null), staged.rows(it.id),
    )
}.sortedWith(compareBy<PartStockRow, String>(Text.ALPHABETICAL) { it.name }.thenBy { it.partId })

/** Das fichas vigentes, por peça: onde ela é usada ([uses]) e as etapas em que pode parar no estoque ([stages]). */
data class PartSheets(val uses: Map<UUID, List<PartUse>>, val stages: Map<UUID, List<String>>)

/**
 * Por peça, onde ela é usada: dos produtos ativos ([active]), como nos insumos das fichas vigentes, só a última versão
 * publicada de cada um ([published]); se ela tem saída (produto intermediário), o produto fica de fora, e as linhas sem `partId`
 * também. Só os corpos das versões escolhidas são lidos, de uma vez ([read]). Cada lista sai pelo nome do produto. Das
 * mesmas fichas saem as etapas da peça, na ordem dos roteiros, sem a última de cada um: depois dela a peça é pronta.
 */
fun partSheets(published: List<PublishedProduct>, active: Set<UUID>, read: (Set<SheetVersion>) -> List<ProductionSheet>): PartSheets {
    val kits = published.filter { it.productId in active }.groupBy { it.productId }.values
        .map { versions -> versions.maxBy { it.version } }
        .filter { it.outputUnitCode == null }
        .mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
    val pieces = read(kits).flatMap { sheet -> sheet.pieces.mapNotNull { piece -> piece.partId?.let { Triple(it, sheet.product, piece) } } }
    val order = compareBy<PartUse, String>(Text.ALPHABETICAL) { it.productName }.thenBy { it.productId }
    val uses = pieces.groupBy({ it.first }, { (_, product, piece) -> PartUse(product.productId, product.name, piece.perKit) })
    val stages = pieces.groupBy({ it.first }, { (_, _, piece) -> piece.steps.dropLast(1).map { it.name } })
    return PartSheets(uses.mapValues { (_, list) -> list.sortedWith(order) }, stages.mapValues { (_, names) -> names.flatten().distinct() })
}

/**
 * Saldo pronto de uma peça com a origem do físico, o custo médio, as etapas em que ela parou, as etapas em que pode parar
 * ([stageNames]) e uma página do histórico de lançamentos.
 */
data class PartDetail(
    val partId: UUID,
    val code: String,
    val name: String,
    val produced: Long,
    val adjusted: Long,
    val assembled: Long,
    val physical: Long,
    val reserved: Long,
    val free: Long,
    val usedIn: List<PartUse>,
    val history: Page<PartEntry>,
    val averageCost: Money?,
    val stages: List<PartStageRow>,
    val stageNames: List<String>,
    /** A conta vê custos do estoque (`stock.data.costs`): a tela mostra o custo médio e pede o custo do inventário. */
    val showsCosts: Boolean,
    /**
     * As livres que a reserva automática oferece às OS ([PartStages.offerable]): as concluídas no lote de uma OS ficam de fora
     * (ADR 0017), e a tela diz por quê.
     */
    val offered: Long = 0,
    /** As OS abertas que guardam a peça no estoque ([inStock]): a perda diz de qual delas a peça saiu. */
    val holders: List<PartHolder> = emptyList(),
) {
    /** As OS dos movimentos de sistema desta página do histórico. */
    fun orderIds(): Set<UUID> = history.items.mapNotNullTo(mutableSetOf()) { it.orderId }

    /** O histórico com o número de cada OS ([numbers]: OS → número); a OS fora do mapa fica sem número. */
    fun numbered(numbers: Map<UUID, Long>) =
        copy(history = history.map { page -> page.map { it.copy(orderNumber = it.orderId?.let(numbers::get)) } })

    /** Quem lançou cada movimento só aparece para quem vê `stock.data.people` ([shown]). */
    fun people(shown: Boolean) = if (shown) this else copy(history = history.map { page -> page.map { it.copy(actorName = null) } })

    companion object {
        private val ASSEMBLING = setOf(PartMoveKind.ASSEMBLY, PartMoveKind.ASSEMBLE_RESERVED)

        /**
         * As peças das OS ([orders]), lançamentos manuais ([manual]) e separações ([effect]), como em [PartBalances.all].
         * Produzidas = concluídas nas OS + o excedente que os apontamentos mandaram ao estoque, líquido dos estornos dele.
         * Montadas = usadas pelas separações (com as dos kits separados que o roteiro do produto tomou) + as que os kits das OS
         * levaram + o que os lançamentos de montagem tiraram, líquido dos estornos deles; os demais lançamentos são inventário e
         * ajustes. Assim, físico = produzidas + ajustes - montadas, tudo da pronta. Reservadas = as manuais, as das separações
         * em aberto e as que as OS abertas guardam. O custo do histórico só aparece para quem vê custos
         * ([StagedStock.costs]).
         */
        fun of(
            part: CatalogEntry,
            orders: OrderParts?,
            manual: List<PartMoveTotal>,
            effect: AssemblyEffect?,
            sheets: PartSheets,
            staged: StagedStock,
            history: Page<PartEntry>,
        ): PartDetail {
            val ready = staged.totals.find { it.partId == part.id && it.stage == null }
            val moved = PartBalance(manual.sumOf { it.physical }, manual.sumOf { it.reserved }, writtenOff = ready?.writtenOff ?: 0)
            val taken = orders?.separated ?: 0
            val used = (effect?.used ?: 0) + (orders?.assembled ?: 0) + taken
            val balance = PartBalances.of(orders?.completed, moved, used, (effect?.reserved ?: 0) - taken, orders?.held ?: 0)
            val (assembly, others) = manual.partition { (it.reverses ?: it.kind) in ASSEMBLING }
            val (excess, adjustments) = others.partition { (it.reverses ?: it.kind) == PartMoveKind.EXCESS }
            val produced = (orders?.completed ?: 0) + excess.sumOf { it.physical }
            val adjusted = adjustments.sumOf { it.physical }
            val assembled = used - assembly.sumOf { it.physical }
            val offered = PartStages.offerable(null, balance.free, ready?.unreserved ?: 0)
            val shown = history.map { page ->
                page.map { it.copy(unitCost = it.unitCost?.takeIf { staged.costs }, reversible = it.reversibleWith(ready)) }
            }
            return PartDetail(
                part.id, part.code, part.name, produced, adjusted, assembled, balance.physical, balance.reserved,
                balance.free, sheets.uses[part.id].orEmpty(), shown, staged.average(part.id, null), staged.rows(part.id),
                sheets.stages[part.id].orEmpty(), staged.costs, maxOf(0, offered),
                orders?.holders.orEmpty().inStock(balance),
            )
        }
    }
}
