package erp.production.domain

import erp.production.api.StageReport
import erp.production.domain.MaterialUse.Pieces
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.ReservationLine
import erp.stock.api.StockPart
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
    fun need(order: ProductionOrder, reports: List<StageReport>, pieceIndex: Int): Int =
        RoutingProgress.balances(order, reports)[pieceIndex].firstOrNull()?.available?.coerceAtLeast(0)?.toInt() ?: 0

    /**
     * A etapa da rota em que entra a peça parada no estoque em [stage]: a seguinte a ela, ou o tamanho da rota na pronta (nula);
     * nula quando a rota não tem a etapa.
     */
    fun target(route: List<RouteStep>, stage: String?): Int? =
        if (stage == null) route.size else route.indexOfFirst { it.name == stage }.takeIf { it >= 0 }?.plus(1)

    /** A etapa do estoque de onde veio a [part] e para onde volta: a anterior à de entrada na rota da OS. */
    fun stage(order: ProductionOrder, part: StockPart): String = order.pieces[part.pieceIndex].steps[part.stepIndex - 1].name

    /** As [parts] que a OS ainda não recebeu. A OS de subproduto nunca recebe: a peça dela não é cadastrada. */
    fun receivable(order: ProductionOrder, parts: List<StockPart>): List<StockPart> {
        check(!order.producesSubproduct) { "A OS de subproduto não recebe peças do estoque" }
        return parts.filter { part -> order.stockParts.none { it.movementId == part.movementId } }
    }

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
     * O item direto (a caixa) dos kits que as [parts] completam ao chegar, com os [reports] da OS: sai na recepção, porque
     * nenhum apontamento termina esses kits; os kits que o apontamento termina seguem levando o dele.
     */
    fun directDebit(order: ProductionOrder, reports: List<StageReport>, parts: List<StockPart>): List<ReservationLine> {
        val received = order.copy(stockParts = order.stockParts + parts)
        val kits = RoutingProgress.finished(order, reports) to RoutingProgress.finished(received, reports)
        return lines(order, MaterialUse.direct(order, kits.first, kits.second))
    }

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
    fun leftovers(order: ProductionOrder, reports: List<StageReport>): List<Pair<StockPart, Int>> {
        val balances = RoutingProgress.balances(order, reports)
        return order.stockParts.filter { it.stepIndex < order.pieces[it.pieceIndex].steps.size }
            .groupBy { it.pieceIndex to it.stepIndex }.flatMap { (at, parts) ->
                var left = minOf(parts.sumOf { it.quantity.toLong() }, balances[at.first][at.second].available)
                parts.mapNotNull { part ->
                    minOf(part.quantity.toLong(), left).also { left -= it }.takeIf { it > 0 }?.let { part to it.toInt() }
                }
            }
    }
}
