package erp.planning.domain

import erp.engineering.api.ItemComposition
import erp.engineering.api.ProductionSheet
import erp.planning.api.DaySale
import erp.planning.api.FortnightItem
import erp.planning.api.FortnightTrend
import erp.planning.api.FortnightView
import erp.planning.api.Source
import erp.production.api.OrderView
import erp.shared.kernel.Quantity
import erp.stock.api.StockMaterial
import erp.stock.api.planning.ItemUse
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * O que a análise da quinzena lê: as vendas e as saídas da janela, a última ficha de cada produto e kit ([sheets], sem a de
 * produto intermediário), a última de cada peça e produto intermediário ([compositions]), o cadastro de materiais da fábrica e quais são
 * produto intermediário, o livre de cada item (material, peça e acabado) e o que já está em produção.
 */
internal data class FortnightInput(
    val window: Window,
    val zone: ZoneId,
    val sales: List<DaySale>,
    val uses: List<ItemUse>,
    val sheets: List<ProductionSheet>,
    val compositions: Map<UUID, ItemComposition>,
    val materials: List<StockMaterial>,
    val intermediateProducts: Set<UUID>,
    val free: Map<UUID, Quantity>,
    val inProduction: Map<UUID, Quantity>,
)

private val NO_USE = List(FORTNIGHT_DAYS) { Quantity.ZERO }

/** O que falta entregar de cada OS liberada: a de intermediário pelo que a conferência já resolveu, a de kit pelo conferido. */
internal fun inProduction(orders: List<OrderView>, received: Map<UUID, Int>, settled: Map<UUID, Long>): Map<UUID, Quantity> {
    val open = HashMap<UUID, Long>()
    orders.forEach { order ->
        val (item, done) = order.output?.let { it.materialId to (settled[order.id] ?: 0L) }
            ?: (order.productId to (received[order.id] ?: 0).toLong())
        open.merge(item, maxOf(0L, order.quantity - done), Long::plus)
    }
    return open.mapValues { Quantity.of(BigDecimal.valueOf(it.value)) }
}

/** A análise: a tendência de cada item, a cascata pelas fichas e as cinco áreas, só com o item que teve saída ou pedido. */
internal fun fortnight(input: FortnightInput, asOf: Instant): FortnightView = FortnightPlan(input).view(asOf)

/** A análise de uma quinzena. A ficha com saída intermediária (formato antigo) fica de fora; o produto só de kit entra sem ficha. */
internal class FortnightPlan(private val input: FortnightInput) {
    private val current = input.sheets.filter { it.output == null }
    private val bundles = current.filter { it.bundleLines.isNotEmpty() }.map { it.product.productId }
    private val products = current.filter { it.bundleLines.isEmpty() }
    private val parts = products.flatMap { sheet -> sheet.pieces.mapNotNull { it.partId } }.toSet()
    private val bundled = current.flatMap { sheet -> sheet.bundleLines.map { it.productId } }.toSet() -
        current.map { it.product.productId }.toSet()
    private val raw = input.materials.map { it.id }.filter { it !in input.intermediateProducts }
    private val names = input.names()
    private val units = input.materials.associate { it.id to it.unitCode }
    private val lines = current.associate { sheet ->
        sheet.product.productId to sheet.bundleLines.map { Source(it.productId, it.name, Quantity.of(BigDecimal(it.perBundle))) }
    }
    private val sold = dailyByDate(input.sales, input.window)
    private val used = dailyByInstant(input.uses, input.zone, input.window)
    private val needs = cascade(nodes())

    fun view(asOf: Instant): FortnightView = with(input.window) {
        FortnightView(
            asOf,
            expiresAt(input.zone),
            first,
            today,
            next,
            area(raw, sale = false),
            area(input.intermediateProducts, sale = false),
            area(parts, sale = false),
            area(products.map { it.product.productId } + bundled, sale = true),
            area(bundles, sale = true),
        )
    }

    private fun nodes(): List<Node> = current.map { node(it.product.productId, it.inputs(), sale = true) } +
        bundled.map { node(it, emptyMap(), sale = true) } +
        (parts + input.intermediateProducts).map { node(it, input.compositions[it].inputs(), sale = false) } +
        raw.map { node(it, emptyMap(), sale = false, whole = false) }

    private fun node(id: UUID, inputs: Map<UUID, Quantity>, sale: Boolean, whole: Boolean = true) =
        Node(id, inputs, freeOf(id), input.inProduction[id] ?: Quantity.ZERO, if (sale) forecast(id) else Quantity.ZERO, whole)

    private fun series(id: UUID, sale: Boolean) = (if (sale) sold else used)[id] ?: NO_USE

    private fun forecast(id: UUID) = units(trend(series(id, sale = true)).forecast)

    private fun freeOf(id: UUID) = input.free[id] ?: Quantity.ZERO

    private fun area(ids: Collection<UUID>, sale: Boolean): List<FortnightItem> =
        ids.mapNotNull { item(it, sale) }.filter { it.total > Quantity.ZERO || it.demand > Quantity.ZERO }.sortedWith(ACTION_FIRST)

    /** Em produção só existe no kit, no produto e no produto intermediário: a peça é feita dentro da OS do produto. */
    private fun item(id: UUID, sale: Boolean): FortnightItem? {
        val need = needs.getValue(id)
        val trend = trend(series(id, sale))
        return FortnightItem(
            id,
            names[id] ?: return null,
            units[id],
            series(id, sale),
            trend.total,
            FortnightTrend(trend.direction, trend.change, trend.slope),
            if (sale) units(trend.forecast) else null,
            need.demand,
            freeOf(id),
            if (sale || id in input.intermediateProducts) input.inProduction[id] ?: Quantity.ZERO else null,
            need.suggestion,
            need.sources.map { (source, quantity) -> Source(source, names[source].orEmpty(), quantity) }.sortedWith(BY_NAME),
            lines[id].orEmpty(),
        )
    }
}

/** O previsto da venda sobe ao inteiro: não se vende meio kit. */
private fun units(forecast: Quantity) = Quantity.of(forecast.value.setScale(0, RoundingMode.CEILING))

private val BY_NAME = compareBy<Source, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id }

/** Primeiro o que tem sugestão, depois o "em dia", cada grupo por nome. */
private val ACTION_FIRST = compareBy<FortnightItem> { it.suggestion.isZero }
    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    .thenBy { it.id }

/** O nome de cada item: do cadastro de materiais, das fichas (produto e kit), das peças e dos produtos dos kits. */
private fun FortnightInput.names(): Map<UUID, String> {
    val names = HashMap<UUID, String>()
    materials.forEach { names[it.id] = it.name }
    sheets.forEach { sheet ->
        names[sheet.product.productId] = sheet.product.name
        sheet.pieces.forEach { piece -> piece.partId?.let { names.putIfAbsent(it, piece.name) } }
        sheet.bundleLines.forEach { names.putIfAbsent(it.productId, it.name) }
    }
    return names
}

/** A peça e o produto intermediário levam os insumos da última ficha deles; sem ficha, nada. */
private fun ItemComposition?.inputs(): Map<UUID, Quantity> = this?.inputs.orEmpty().associate { it.materialId to it.perUnit }

/**
 * O kit leva os produtos dele e o produto, as peças pela ficha delas (somadas por peça); os dois, os itens diretos. A peça do
 * formato antigo, sem ficha, vem nos itens diretos.
 */
private fun ProductionSheet.inputs(): Map<UUID, Quantity> {
    val inputs = HashMap<UUID, Quantity>(direct)
    bundleLines.forEach { inputs.merge(it.productId, Quantity.of(BigDecimal(it.perBundle)), Quantity::plus) }
    pieces.forEach { piece -> piece.partId?.let { inputs.merge(it, Quantity.of(BigDecimal(piece.perKit)), Quantity::plus) } }
    return inputs
}
