package erp.production.application

import erp.production.api.ExternalKitBacklog
import erp.production.api.StageReport
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.StockParts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.OrderDebit
import erp.stock.api.PartDemand
import erp.stock.api.StockNeed
import erp.stock.api.StockPart
import erp.stock.api.StockReservations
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
    private val external: ExternalKitBacklog,
    private val boxes: StockPartBoxes,
) : PartDemand {
    /**
     * Grava as peças novas em cada OS, devolve ao livre o material que elas deixam de usar (Decisão 9), numa leitura só, e
     * baixa a caixa dos kits que as prontas completam ([StockParts.directDebit]), pela reserva, com a chave da recepção; a
     * repetição não muda nada. As contas dos materiais das OS travam juntas, antes da devolução e da baixa. Os apontamentos só
     * são lidos quando chega peça pronta.
     */
    @Transactional(propagation = MANDATORY)
    override fun receive(group: GroupId, plant: PlantId, parts: Map<UUID, List<StockPart>>, actor: Actor) {
        val received = StockParts.receivable(orders.orders(plant, parts.keys), parts)
        if (received.isEmpty()) return
        stockParts.add(plant, received.mapKeys { it.key.id })
        reservations.lock(plant, received.keys.flatMap { order -> order.materials.map { it.materialId } })
        reservations.reduce(plant, StockParts.materialsToRelease(received))
        debitBoxes(group, plant, StockParts.completing(received), actor)
    }

    /** A caixa de cada OS que recebeu prontas numa baixa só, com os apontamentos das OS abertas lidos uma vez. */
    private fun debitBoxes(group: GroupId, plant: PlantId, ready: Map<ProductionOrder, List<StockPart>>, actor: Actor) {
        if (ready.isEmpty()) return
        boxes.debit(group, plant, ready, reports.forOpenOrders(plant), actor)
    }

    /**
     * As OS liberadas e abertas que podem receber a peça [part] parada em [stage] (cadastrada, com a etapa na rota e lote
     * não iniciado), travadas em ordem de liberação, com o que cada uma pede relido depois da trava: uma leitura das OS, a
     * trava, uma leitura dos apontamentos e uma de Terceiros (a peça mandada da 1ª etapa já iniciou o lote, R1-07).
     */
    @Transactional(propagation = MANDATORY)
    override fun lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed> {
        val wanted = PartNeeds.at(stage)
        fun needs(order: ProductionOrder, reports: List<StageReport>) = PartNeeds.of(order, reports, wanted).filter { it.partId == part }
        val candidates = orders.released(plant).filter { needs(it, emptyList()).isNotEmpty() }
        if (candidates.isEmpty()) return emptyList()
        val locked = external.routed(plant, stockParts.lockReleased(plant, candidates.map { it.id }))
        val reported = reports.forOpenOrders(plant)
        return locked.flatMap { needs(it, reported[it.id].orEmpty()) }
    }
}

/** A caixa dos kits que as prontas completam ao chegar à OS ([StockParts.directDebit]) sai pela reserva, numa baixa só. */
@Component
class StockPartBoxes(private val reservations: StockReservations, private val clock: Clock) {
    /** As peças que cada OS de [ready] acabou de receber, com os apontamentos dela em [reported]; sem kit completo, nenhuma baixa. */
    fun debit(
        group: GroupId,
        plant: PlantId,
        ready: Map<ProductionOrder, List<StockPart>>,
        reported: Map<UUID, List<StageReport>>,
        actor: Actor,
    ) {
        val debits = ready.mapNotNull { (order, fresh) -> box(order, reported[order.id].orEmpty(), fresh) }
        if (debits.isEmpty()) return
        reservations.consume(group, plant, debits, actor, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS))
    }

    /** A baixa da caixa da OS, com a chave da recepção; sem kit completo, nenhuma. */
    private fun box(order: ProductionOrder, reports: List<StageReport>, fresh: List<StockPart>): OrderDebit? {
        val box = StockParts.directDebit(order, reports, fresh)
        if (box.isEmpty()) return null
        return OrderDebit(order.id, UUID.nameUUIDFromBytes("receive:${order.id}:${fresh.first().movementId}".toByteArray()), box)
    }
}
