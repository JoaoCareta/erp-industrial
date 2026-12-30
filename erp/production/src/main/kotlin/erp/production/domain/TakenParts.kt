package erp.production.domain

import erp.production.api.OrderStatus
import erp.production.api.StageReport
import erp.stock.api.Separation
import java.time.Instant
import java.util.UUID

/**
 * As peças que a separação antiga tirou da própria OS (decisão de 30/12/2026): antes de a OS guardar as concluídas nela, a
 * separação só gravava as prontas do estoque ([Separation.held]). As concluídas que ela levou saem do que já está gravado: as que a
 * OS tinha terminado até a hora da separação ([Separation.madeAt]), menos as que os kits dela e as separações anteriores já
 * tinham levado. Na separação que gravou tudo a conta dá zero, e nada muda.
 *
 * ponytail: as devolvidas pelo terceiro não têm hora na Produção e ficam de fora, e a conferência conta pela quantidade de agora;
 * gravar as duas horas resolve, se aparecer OS antiga assim.
 */
internal object TakenParts {
    /**
     * Das peças [part] que a [separation] gravou como da OS, com [perKit] por kit, as que estão fora dela: a cancelada devolveu o
     * resto.
     */
    fun out(separation: Separation, part: UUID?, perKit: Int): Long {
        val held = (separation.held[part] ?: 0).toLong()
        return if (separation.cancelled) minOf(held, separation.consumed.toLong() * perKit) else held
    }

    /** A OS aberta em que alguma separação levou mais peças do que gravou como da OS: só ela precisa da conta. */
    fun unclear(work: OrderInWork): Boolean = work.order.status == OrderStatus.RELEASED && lines(work).any { (part, index) ->
        work.separations.any { it.madeAt != null && beyond(work, it, index, part) > 0 }
    }

    /** A OS com as concluídas que cada separação levou somadas às gravadas; [checked] dá os kits conferidos até uma hora. */
    fun of(work: OrderInWork, reports: List<StageReport>, checked: (Instant) -> Long): OrderInWork =
        lines(work).entries.fold(work) { known, (part, index) ->
            val taken = taken(known, reports, checked, index, part)
            known.separations.filter { (taken[it.id] ?: 0) > 0 }.fold(known) { changed, separation ->
                val held = (separation.held[part] ?: 0) + taken.getValue(separation.id).toInt()
                changed.with(separation.copy(held = separation.held + (part to held)))
            }
        }

    /** A linha de cada peça cadastrada da OS; a repetida conta uma vez, na última linha, como na separação. */
    private fun lines(work: OrderInWork): Map<UUID, Int> =
        work.parts.mapIndexedNotNull { index, part -> part?.let { it to index } }.toMap()

    /** As peças dos kits da [separation] que ela não gravou como da OS. */
    private fun beyond(work: OrderInWork, separation: Separation, index: Int, part: UUID): Long {
        val perKit = work.order.pieces[index].perKit
        return SeparatedKits.of(listOf(separation)) * perKit - out(separation, part, perKit)
    }

    /**
     * Quantas concluídas da linha [index] cada separação levou além das gravadas. Nunca passa do que a OS ainda tem: os kits dela
     * que já saíram ficam com as peças deles. As gravadas contam inteiras na vez das separações seguintes, também as da cancelada: não se
     * sabe se elas voltaram antes, e na dúvida a peça segue com a OS.
     */
    private fun taken(
        work: OrderInWork,
        reports: List<StageReport>,
        checked: (Instant) -> Long,
        index: Int,
        part: UUID,
    ): Map<UUID, Long> {
        val perKit = work.order.pieces[index].perKit
        var spare = spare(work, reports, checked(Instant.MAX), index)
        var (fromReady, fromDone) = 0L to 0L
        return work.separations.associate { separation ->
            val at = separation.madeAt ?: Instant.MIN
            val held = (separation.held[part] ?: 0).toLong()
            val ready = minOf(held, readyAt(work.order, index, at) - fromReady).coerceAtLeast(0)
            val done = doneAt(work.order, reports, index, at) - ownKits(work, separation, checked) * perKit - fromDone - (held - ready)
            val taken = minOf(beyond(work, separation, index, part), done, spare).coerceAtLeast(0)
            fromReady += ready
            fromDone += held - ready + taken
            spare -= taken
            separation.id to taken
        }
    }

    /** O que a OS ainda tem da linha [index], sem o que os kits dela ([checked], os conferidos) e as separações já levaram. */
    private fun spare(work: OrderInWork, reports: List<StageReport>, checked: Long, index: Int): Long {
        val order = work.order
        val made = (RoutingProgress.balances(work, reports)[index].lastOrNull()?.done ?: 0) + StockParts.ready(order, index)
        val taken = AssemblyQueue.taken(work, reports)
        val routed = order.productSteps.isNotEmpty()
        val own = ReceiptPolicy.routed(checked.toInt(), 0, work.separations, taken, work.partner.sentKits, routed)
        return made - order.lost(index) - own * order.pieces[index].perKit - SeparatedKits.held(work, index)
    }

    /** As prontas do estoque que a OS tinha recebido até [at]; a recebida sem hora é anterior a toda separação com esta conta. */
    private fun readyAt(order: ProductionOrder, index: Int, at: Instant): Long = order.stockParts
        .filter { it.pieceIndex == index && it.stepIndex == order.pieces[index].steps.size && (it.receivedAt ?: Instant.MIN) <= at }
        .sumOf { it.quantity.toLong() }

    /** As concluídas na última etapa da linha [index] até [at], sem as que tinham quebrado. */
    private fun doneAt(order: ProductionOrder, reports: List<StageReport>, index: Int, at: Instant): Long {
        val last = order.pieces[index].steps.lastIndex
        val done = reports.filter { !it.reversed && it.pieceIndex == index && it.stepIndex == last && it.occurredAt <= at }
        val lost = order.lostParts.filter { it.pieceIndex == index && (it.at ?: Instant.MAX) <= at }
        return done.sumOf { it.quantity.toLong() } - lost.sumOf { it.quantity.toLong() }
    }

    /**
     * Os kits da própria OS que já tinham saído quando a [separation] foi feita: com roteiro do produto, os que a 1ª etapa tinha
     * tomado ([Separation.assembledBefore]); sem ele, os conferidos. As separações anteriores a ela saem antes.
     */
    private fun ownKits(work: OrderInWork, separation: Separation, checked: (Instant) -> Long): Long {
        val at = separation.madeAt ?: Instant.MIN
        val before = if (work.order.productSteps.isNotEmpty()) separation.assembledBefore.toLong() else checked(at)
        val earlier = work.separations.takeWhile { it.id != separation.id }
        return before - SeparatedKits.used(earlier, before).values.sum()
    }
}
