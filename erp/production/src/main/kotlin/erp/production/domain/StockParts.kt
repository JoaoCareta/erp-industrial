package erp.production.domain

import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.domain.MaterialUse.Pieces
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.KitBalance
import erp.stock.api.production.ReservationLine
import erp.stock.api.production.StageTarget
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockPart
import java.math.BigDecimal
import java.util.UUID

/**
 * Peças do estoque na OS (Decisões 3, 4, 8 e 9 do plano do estoque de peças). A peça recebida na etapa k do roteiro dela não
 * passa pelas etapas anteriores: sai do lote da primeira etapa, entra no disponível de k e, em `k == steps.size` (pronta), conta
 * direto nos kits da OS, nunca nas peças concluídas ([ProductionOrder.completedParts]).
 */
object StockParts {
    /** As peças do estoque recebidas pela peça [pieceIndex], somadas pela etapa em que entram. */
    internal fun received(order: ProductionOrder, pieceIndex: Int): Map<Int, Long> =
        order.stockParts.filter { it.pieceIndex == pieceIndex }.groupBy { it.stepIndex }
            .mapValues { (_, parts) -> parts.sumOf { it.quantity.toLong() } }

    /** As peças prontas do estoque recebidas pela peça [pieceIndex]. */
    internal fun ready(order: ProductionOrder, pieceIndex: Int): Long =
        received(order, pieceIndex)[order.pieces[pieceIndex].steps.size] ?: 0

    /**
     * A necessidade da peça [pieceIndex]: o lote ainda não iniciado, o disponível da primeira etapa. As peças em processo não são
     * trocadas, para a OS não sobrar peça (Decisão 3).
     */
    fun need(work: OrderInWork, reports: List<StageReport>, pieceIndex: Int): Int =
        RoutingProgress.balances(work, reports)[pieceIndex].firstOrNull()?.available?.coerceAtLeast(0)?.toInt() ?: 0

    /** A necessidade da peça [pieceIndex] antes de qualquer trabalho na OS: o teto do [need], que só a [order] basta para contar. */
    fun unstarted(order: ProductionOrder, pieceIndex: Int): Int =
        if (order.pieces[pieceIndex].steps.isEmpty()) 0 else passing(order, pieceIndex, 0).coerceAtLeast(0).toInt()

    /**
     * A etapa da rota em que entra a peça parada no estoque em [stage]: a seguinte a ela, ou o tamanho da rota na pronta (nula);
     * nula quando a rota não tem a etapa ou ela é a última, porque só a pronta conta nos kits e volta como pronta.
     */
    fun target(route: List<RouteStep>, stage: String?): Int? =
        if (stage == null) route.size else route.indexOfFirst { it.name == stage }.takeIf { it in 0 until route.lastIndex }?.plus(1)

    /** A etapa do estoque de onde veio a [part] e para onde volta: a anterior à de entrada na rota da OS. */
    fun stage(order: ProductionOrder, part: StockPart): String = order.pieces[part.pieceIndex].steps[part.stepIndex - 1].name

    /** As [parts] que a OS ainda não recebeu. A OS de produto intermediário nunca recebe: a peça dela não é cadastrada. */
    fun receivable(order: ProductionOrder, parts: List<StockPart>): List<StockPart> {
        check(!order.producesIntermediateProduct) { "A OS de produto intermediário não recebe peças do estoque" }
        return parts.filter { part -> order.stockParts.none { it.movementId == part.movementId } }
    }

    /** As peças de [parts] (OS → peças) que cada uma das [orders] ainda não recebeu; a OS sem peça nova fica de fora. */
    fun receivable(orders: List<ProductionOrder>, parts: Map<UUID, List<StockPart>>): Map<ProductionOrder, List<StockPart>> =
        orders.associateWith { receivable(it, parts[it.id].orEmpty()) }.filterValues { it.isNotEmpty() }

    /** O material que cada OS deixa de usar com as peças [received] ([materialsToRelease]), pela OS. */
    fun materialsToRelease(received: Map<ProductionOrder, List<StockPart>>): Map<UUID, List<ReservationLine>> =
        received.entries.associate { (order, parts) -> order.id to materialsToRelease(order, parts) }

    /** As OS de [received] que recebem alguma peça pronta: só elas podem completar kits na recepção ([directDebit]). */
    fun completing(received: Map<ProductionOrder, List<StockPart>>): Map<ProductionOrder, List<StockPart>> =
        received.filter { (order, parts) -> parts.any { it.stepIndex == order.pieces[it.pieceIndex].steps.size } }

    /**
     * O material que a OS deixa de usar ao receber as [parts] (Decisão 9): em cada etapa anterior à de entrada, o consumo
     * automático das peças que passavam por ela menos o das que passam agora, pela conta do [MaterialUse]. A placa só libera
     * cortes inteiros, e o item direto não muda: os kits continuam os mesmos.
     */
    fun materialsToRelease(order: ProductionOrder, parts: List<StockPart>): List<ReservationLine> {
        val after = order.copy(stockParts = order.stockParts + parts)
        val released = order.pieces.indices.flatMap { index ->
            order.pieces[index].steps.indices.flatMap { step ->
                fun used(on: ProductionOrder) = MaterialUse.automatic(order, index, step, Pieces(0), Pieces(passing(on, index, step)))
                val now = used(after)
                used(order).map { (material, used) -> material to used - (now[material] ?: BigDecimal.ZERO) }
            }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.fold(BigDecimal.ZERO, BigDecimal::add) }
        return lines(order, released)
    }

    /**
     * O item direto (a caixa) dos kits que peças vindas de fora do roteiro completam ao chegar, as prontas do estoque ou as que o
     * terceiro devolveu: a OS [before] e [after] a chegada, com os [reports] dela. Sai na chegada, porque nenhum apontamento
     * termina esses kits; os kits que o apontamento termina seguem levando o dele.
     */
    fun directDebit(before: OrderInWork, after: OrderInWork, reports: List<StageReport>): List<ReservationLine> =
        lines(before.order, MaterialUse.direct(before.order, RoutingProgress.boxed(before, reports), RoutingProgress.boxed(after, reports)))

    private fun lines(order: ProductionOrder, amounts: Map<UUID, BigDecimal>) = order.materials.mapNotNull { material ->
        amounts[material.materialId]?.takeIf { it.signum() > 0 }?.let {
            ReservationLine(material.materialId, material.unitId, Quantity.of(it), material.name, material.unitCode)
        }
    }

    /** As peças do lote da peça [pieceIndex] que passam pela etapa [stepIndex]: o lote menos as recebidas depois dela. */
    private fun passing(order: ProductionOrder, pieceIndex: Int, stepIndex: Int): Long =
        order.quantity.toLong() * order.pieces[pieceIndex].perKit -
            order.stockParts.filter { it.pieceIndex == pieceIndex && it.stepIndex > stepIndex }.sumOf { it.quantity.toLong() }

    /**
     * O que a OS devolve ao estoque no encerramento (Decisão 8): de cada etapa k fora da pronta, o menor entre as recebidas em k
     * e o disponível de k, repartido pelas peças recebidas na ordem em que chegaram (cada uma volta com o custo dela). As
     * recebidas prontas não voltam: já estão no saldo pronto (Decisão 4).
     */
    fun leftovers(work: OrderInWork, reports: List<StageReport>): List<Pair<StockPart, Int>> {
        val order = work.order
        val balances = RoutingProgress.balances(work, reports)
        return order.stockParts.filter { it.stepIndex < order.pieces[it.pieceIndex].steps.size }
            .groupBy { it.pieceIndex to it.stepIndex }.flatMap { (at, parts) ->
                var left = minOf(parts.sumOf { it.quantity.toLong() }, balances[at.first][at.second].available)
                parts.mapNotNull { part ->
                    minOf(part.quantity.toLong(), left).also { left -= it }.takeIf { it > 0 }?.let { part to it.toInt() }
                }
            }
    }
}

/** O que a OS pede do estoque de peças (Decisão 7 do plano do estoque de peças): na liberação e em cada entrada. */
object PartNeeds {
    /**
     * Cada peça cadastrada da OS com lote não iniciado ([StockParts.need]), com os alvos que [targets] dá pela rota dela; sem
     * alvo, a peça não pede. A OS de produto intermediário e a peça sem cadastro (OS antiga) não pedem.
     */
    fun of(work: OrderInWork, reports: List<StageReport>, targets: (List<RouteStep>) -> List<StageTarget>): List<StockNeed> =
        needs(work.order, targets) { StockParts.need(work, reports, it) }

    /** O que a [order] pede antes de qualquer trabalho nela ([StockParts.unstarted]): na liberação e, na aberta, o teto do [of]. */
    fun unstarted(order: ProductionOrder, targets: (List<RouteStep>) -> List<StageTarget>): List<StockNeed> =
        needs(order, targets) { StockParts.unstarted(order, it) }

    private fun needs(order: ProductionOrder, targets: (List<RouteStep>) -> List<StageTarget>, need: (Int) -> Int): List<StockNeed> {
        if (order.producesIntermediateProduct) return emptyList()
        return order.pieces.mapIndexedNotNull { index, piece ->
            val part = piece.partId ?: return@mapIndexedNotNull null
            val wanted = targets(piece.steps)
            val quantity = if (wanted.isEmpty()) 0 else need(index)
            StockNeed(order.id, index, part, quantity, wanted).takeIf { quantity > 0 }
        }
    }

    /** Os alvos da liberação: da pronta até a primeira etapa, o mais adiantado primeiro (Decisão 7). */
    fun everyStage(route: List<RouteStep>): List<StageTarget> = (listOf(null) + route.map { it.name }.asReversed()).distinct()
        .mapNotNull { stage -> StockParts.target(route, stage)?.let { StageTarget(stage, it) } }

    /** O alvo da entrada na etapa [stage]: só ela, quando a rota a tem. */
    fun at(stage: String?): (List<RouteStep>) -> List<StageTarget> =
        { route -> listOfNotNull(StockParts.target(route, stage)?.let { StageTarget(stage, it) }) }

    /** Os produtos prontos que o lote da OS de kit de produtos leva (ADR 0028), diante do disponível de acabados [finished]. */
    fun products(lines: List<OrderBundleLine>, kits: Int, finished: Map<UUID, KitBalance>): List<MaterialAvailability> = lines.map { line ->
        val required = Quantity.of((line.perBundle.toLong() * kits).toBigDecimal())
        val free = Quantity.of((finished[line.productId]?.available ?: 0).toBigDecimal())
        MaterialAvailability(line.productId, line.name, "", required, free, MaterialNeed.uncovered(required, free))
    }

    /**
     * Os materiais que a liberação reserva, já líquidos: o necessário menos o que as [parts] recebidas nela deixam de usar
     * ([StockParts.materialsToRelease]), nunca abaixo de zero.
     */
    fun reservation(order: ProductionOrder, parts: List<StockPart>): List<OrderMaterial> {
        val released = StockParts.materialsToRelease(order, parts).associate { it.materialId to it.quantity }
        return order.materials.map { it.copy(required = maxOf(Quantity.ZERO, it.required - (released[it.materialId] ?: Quantity.ZERO))) }
    }

    /**
     * O que as [parts] recebidas na liberação poupam de cada material (o necessário menos o [reservation]), só onde poupam: a
     * liberação o lança como reservado e devolvido (Decisão 9), para a falta e a cobertura contarem o necessário inteiro.
     */
    fun spared(order: ProductionOrder, parts: List<StockPart>): List<OrderMaterial> =
        order.materials.zip(reservation(order, parts)) { full, net -> full.copy(required = full.required - net.required) }
            .filter { it.required > Quantity.ZERO }
}
