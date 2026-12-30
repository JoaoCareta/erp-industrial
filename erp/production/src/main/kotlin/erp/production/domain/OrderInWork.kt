package erp.production.domain

import erp.production.api.OrderStatus
import erp.production.api.PartnerStep
import erp.shared.kernel.StepTarget
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.Separation
import erp.stock.api.production.StockPart
import java.util.UUID

/**
 * A OS com tudo o que aconteceu com ela fora da própria linha (ADR 0041): as [separations] do Planejamento ([SeparatedKits]),
 * cujos kits entram na 1ª etapa do roteiro do produto, o que terceiros fazem nela ([partner]) e as unidades que
 * terminaram o roteiro do produto e se perderam sem conferência ([finishedLost]). Só `OrderProgress` a monta, com as quatro
 * partes: a conta que precisa delas pede este tipo, e a [ProductionOrder] sozinha não serve no lugar. [parts] é a peça cadastrada
 * de cada linha: na OS antiga, que não a gravou ([ProductionOrder.lacksPartIds]), a da ficha publicada.
 */
class OrderInWork internal constructor(
    val order: ProductionOrder,
    val separations: List<Separation>,
    val partner: PartnerProgress,
    val finishedLost: Long,
    val parts: List<UUID?> = order.pieces.map { it.partId },
) {
    /** A peça cadastrada da linha [index] do roteiro. */
    fun partOf(index: Int): UUID = checkNotNull(parts[index]) { "Peça do roteiro sem cadastro na ficha publicada" }

    /**
     * As peças que o apontamento [report] pôs no estoque de peças ([ProductionOrder.completedParts]): o concluído na última etapa da
     * peça, por peça cadastrada. Vazio no intermediário, no roteiro do produto e nas outras etapas.
     */
    fun completedBy(report: StageReport): Map<UUID, Long> {
        if (order.producesIntermediate) return emptyMap()
        val done = StepTotal(order.id, report.pieceIndex, report.stepIndex, report.quantity.toLong())
        return ProductionOrder.completedParts(listOf(this), mapOf(order.id to listOf(done))).filterValues { it > 0 }
    }

    /** A OS como ficaria com a [separation]: a de mesmo id troca de lugar com ela, e a nova entra por último. */
    fun with(separation: Separation): OrderInWork {
        val known = separations.any { it.id == separation.id }
        val changed = if (known) separations.map { if (it.id == separation.id) separation else it } else separations + separation
        return OrderInWork(order, changed, partner, finishedLost, parts)
    }

    /** A OS como fica com as peças [received] do estoque que acaba de receber ([StockParts]). */
    fun receiving(received: List<StockPart>) =
        OrderInWork(order.copy(stockParts = order.stockParts + received), separations, partner, finishedLost, parts)

    /** A OS como fica com as peças [returned] que o terceiro acaba de devolver. */
    fun returning(returned: PartnerStep) = OrderInWork(order, separations, partner.returning(returned), finishedLost, parts)

    /**
     * Decide o encerramento. Devolve falso quando a OS já foi encerrada com os mesmos dados ([recorded], os gravados; nulo na OS
     * aberta): a repetição com outros é recusada. Kits ou peças ainda com terceiros ([PartnerWork.pending]) impedem o
     * encerramento.
     */
    fun close(closure: Closure, recorded: Closure?, externalKits: Long): Boolean {
        if (recorded != null) {
            ensureNoConflict(closure.repeats(recorded)) { "Esta OS já foi encerrada com outros dados" }
            return false
        }
        ensureNoConflict(order.status == OrderStatus.RELEASED) { "A OS deve estar liberada" }
        ensureNoConflict(externalKits <= 0) { "Há produtos desta OS aguardando entrega de terceiros" }
        val away = PartnerWork.pending(this)
        ensureNoConflict(away.isEmpty()) {
            if (away.all { it.target is StepTarget.Product }) "Há produtos desta OS com terceiros" else "Há peças desta OS com terceiros"
        }
        return true
    }
}

/**
 * O que terceiros fazem na OS, das remessas dela ([all], de Terceiros): as etapas das peças e do produto ([steps]) e os kits da
 * remessa por kit (lotes e complementos), que levam as prontas da OS.
 */
class PartnerProgress(private val all: List<PartnerStep>) {
    private val kits = all.filter { it.target == StepTarget.WholeKit }

    /** As etapas feitas por terceiros ([PartnerWork]). */
    val steps: List<PartnerStep> = all.filterNot { it.target == StepTarget.WholeKit }

    /** Os kits mandados na remessa por kit. */
    val sentKits: Long = kits.sumOf { it.sent }

    /** Dos [sentKits], os que se perderam lá. */
    val lostKits: Long = kits.sumOf { it.lost }

    /** Dos [sentKits], os que ainda estão com o terceiro. */
    val awayKits: Long = kits.sumOf { it.sent - it.returned } - lostKits

    /** O mesmo andamento com mais uma devolução. */
    fun returning(returned: PartnerStep) = PartnerProgress(all + returned)
}
