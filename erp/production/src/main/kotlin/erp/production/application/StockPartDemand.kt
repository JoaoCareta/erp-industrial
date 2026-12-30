package erp.production.application

import erp.production.api.PartnerStep
import erp.production.domain.OrderInWork
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.StageReport
import erp.production.domain.StockParts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.OrderDebit
import erp.stock.api.production.PartDemand
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockPart
import erp.stock.api.production.StockReservations
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * As OS que recebem peças do estoque ([StockParts]): o Estoque pergunta o que cada uma pede ([lockNeeds]) e as entrega
 * ([PartDemand.receive]). Não depende de nada que dependa dela, para o Estoque poder chamá-la sem ciclo de beans.
 */
@Service
class StockPartDemand(
    private val orders: OrderRepository,
    private val stockParts: StockPartOrders,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val progress: OrderProgress,
    private val boxes: StockPartBoxes,
) : PartDemand {
    /**
     * Grava as peças novas em cada OS, devolve ao livre o material que elas deixam de usar (Decisão 9), numa leitura só, e
     * baixa a caixa dos kits que as prontas completam ([StockParts.directDebit]), pela reserva, com a chave da recepção; a
     * repetição não muda nada. As contas dos materiais das OS travam juntas, antes da devolução e da baixa. Os apontamentos e o
     * andamento só são lidos quando chega peça pronta.
     */
    @Transactional(propagation = MANDATORY)
    override fun receive(group: GroupId, plant: PlantId, parts: Map<UUID, List<StockPart>>, actor: Actor) {
        val received = StockParts.receivable(orders.orders(plant, parts.keys), parts)
        if (received.isEmpty()) return
        stockParts.add(plant, received.mapKeys { it.key.id })
        reservations.lock(plant, received.keys.flatMap { order -> order.materials.map { it.materialId } })
        reservations.reduce(plant, StockParts.materialsToRelease(received))
        boxes.debit(group, plant, StockParts.completing(received), { reports.forOrders(plant, received.keys.map { it.id }) }, actor)
    }

    /**
     * As OS liberadas e abertas que podem receber a peça [part] parada em [stage] (cadastrada, com a etapa na rota e lote
     * não iniciado), travadas em ordem de liberação, com o que cada uma pede relido depois da trava: uma leitura das OS, a
     * trava, uma leitura dos apontamentos e uma do andamento (a peça mandada da 1ª etapa já iniciou o lote, R1-07).
     */
    @Transactional(propagation = MANDATORY)
    override fun lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed> {
        val wanted = PartNeeds.at(stage)
        val candidates = orders.released(plant).filter { order -> PartNeeds.unstarted(order, wanted).any { it.partId == part } }
        if (candidates.isEmpty()) return emptyList()
        val locked = progress.orders(plant, stockParts.lockReleased(plant, candidates.map { it.id }))
        val reported = reports.forOrders(plant, locked.map { it.order.id })
        return locked.flatMap { PartNeeds.of(it, reported[it.order.id].orEmpty(), wanted) }.filter { it.partId == part }
    }
}

/**
 * A caixa dos kits que as prontas do estoque ou as devolvidas pelo terceiro completam ao chegar à OS ([StockParts.directDebit])
 * sai pela reserva, numa baixa só.
 */
@Component
class StockPartBoxes(private val progress: OrderProgress, private val reservations: StockReservations, private val clock: Clock) {
    /**
     * As peças prontas que cada OS de [ready] acabou de receber, com os apontamentos dela em [reported]; sem peça pronta, nenhuma
     * leitura, e sem kit completo, nenhuma baixa.
     */
    fun debit(
        group: GroupId,
        plant: PlantId,
        ready: Map<ProductionOrder, List<StockPart>>,
        reported: () -> Map<UUID, List<StageReport>>,
        actor: Actor,
    ) {
        if (ready.isEmpty()) return
        val reports = reported()
        val fresh = ready.mapKeys { it.key.id }
        val debits = progress.orders(plant, ready.keys.toList())
            .mapNotNull { work ->
                val id = work.order.id
                val parts = fresh.getValue(id)
                box(work, work.receiving(parts), reports[id].orEmpty(), "receive:$id:${parts.first().movementId}")
            }
        consume(group, plant, debits, actor)
    }

    /**
     * As peças [returned] que o terceiro devolve à OS [work] na devolução [delivery], ainda não gravada, com os apontamentos
     * [reports] dela; sem kit completo, nenhuma baixa.
     */
    fun debit(
        group: GroupId,
        plant: PlantId,
        work: OrderInWork,
        reports: List<StageReport>,
        returned: PartnerStep,
        delivery: UUID,
        actor: Actor,
    ) = consume(group, plant, listOfNotNull(box(work, work.returning(returned), reports, "return:$delivery")), actor)

    private fun consume(group: GroupId, plant: PlantId, debits: List<OrderDebit>, actor: Actor) {
        if (debits.isEmpty()) return
        reservations.consume(group, plant, debits, actor, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS))
    }

    /** A baixa da caixa da OS [before] e [after] a chegada, com a chave dela ([arrival]); sem kit completo, nenhuma. */
    private fun box(before: OrderInWork, after: OrderInWork, reports: List<StageReport>, arrival: String): OrderDebit? {
        val box = StockParts.directDebit(before, after, reports)
        return if (box.isEmpty()) null else OrderDebit(before.order.id, UUID.nameUUIDFromBytes(arrival.toByteArray()), box)
    }
}
