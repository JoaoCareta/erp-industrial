package erp.production.application

import erp.engineering.api.ProductionCatalog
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
import erp.stock.api.PartStockEntries
import erp.stock.api.StockNeed
import erp.stock.api.StockPart
import erp.stock.api.StockReservations
import erp.stock.api.StockedParts
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * As peças do estoque na OS ([StockParts]): o Estoque as entrega ([PartDemand.receive]) e a OS devolve as que sobraram no
 * encerramento. Não depende de nada que dependa dela, para o Estoque poder chamá-la sem ciclo de beans.
 */
@Service
class OrderStockParts(
    private val orders: OrderRepository,
    private val stockParts: StockPartOrders,
    private val reports: StageReports,
    private val reservations: StockReservations,
    private val entries: PartStockEntries,
    private val catalog: ProductionCatalog,
    private val external: ExternalKitBacklog,
    private val clock: Clock,
) : PartDemand {
    /**
     * Grava as peças novas em cada OS, devolve ao livre o material que elas deixam de usar (Decisão 9), numa leitura só, e
     * baixa a caixa dos kits que as prontas completam ([StockParts.directDebit]), pela reserva, com a chave da recepção; a
     * repetição não muda nada. Os apontamentos só são lidos quando chega peça pronta.
     */
    @Transactional(propagation = MANDATORY)
    override fun receive(group: GroupId, plant: PlantId, parts: Map<UUID, List<StockPart>>, actor: Actor) {
        val received = StockParts.receivable(orders.orders(plant, parts.keys), parts)
        if (received.isEmpty()) return
        stockParts.add(plant, received.mapKeys { it.key.id })
        reservations.reduce(plant, StockParts.materialsToRelease(received))
        debitBoxes(group, plant, StockParts.completing(received), actor)
    }

    /** A caixa de cada OS que recebeu prontas numa baixa só, com os apontamentos das OS abertas lidos uma vez. */
    private fun debitBoxes(group: GroupId, plant: PlantId, ready: Map<ProductionOrder, List<StockPart>>, actor: Actor) {
        if (ready.isEmpty()) return
        val reported = reports.forOpenOrders(plant)
        debit(group, plant, ready.mapNotNull { (order, fresh) -> box(order, reported[order.id].orEmpty(), fresh) }, actor)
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

    /**
     * Na liberação, com a OS travada e antes do material (OS → peças → materiais): a OS pede do estoque da pronta até a primeira
     * etapa ([PartNeeds.everyStage]) e grava as peças recebidas, que devolve; quem libera reserva o material já líquido.
     */
    fun atRelease(group: GroupId, plant: PlantId, order: ProductionOrder, actor: Actor): List<StockPart> {
        val parts = entries.offer(group, plant, PartNeeds.of(order, emptyList(), PartNeeds::everyStage), actor)[order.id].orEmpty()
        if (parts.isNotEmpty()) stockParts.add(plant, mapOf(order.id to parts))
        return parts
    }

    /** As peças que [atRelease] daria agora à OS em rascunho [order], sem reservar nem gravar: a prévia da liberação. */
    fun preview(group: GroupId, plant: PlantId, order: ProductionOrder): List<StockPart> =
        entries.offerable(group, plant, PartNeeds.of(order, emptyList(), PartNeeds::everyStage))[order.id].orEmpty()

    /** A caixa dos kits que as [fresh] completam ao chegar à OS [order] ([StockParts.directDebit]) sai pela reserva. */
    fun debitBox(group: GroupId, plant: PlantId, order: ProductionOrder, reports: List<StageReport>, fresh: List<StockPart>, actor: Actor) =
        debit(group, plant, listOfNotNull(box(order, reports, fresh)), actor)

    /** A baixa da caixa da OS, com a chave da recepção; sem kit completo, nenhuma. */
    private fun box(order: ProductionOrder, reports: List<StageReport>, fresh: List<StockPart>): OrderDebit? {
        val box = StockParts.directDebit(order, reports, fresh)
        if (box.isEmpty()) return null
        return OrderDebit(order.id, UUID.nameUUIDFromBytes("receive:${order.id}:${fresh.first().movementId}".toByteArray()), box)
    }

    private fun debit(group: GroupId, plant: PlantId, debits: List<OrderDebit>, actor: Actor) {
        if (debits.isEmpty()) return
        reservations.consume(group, plant, debits, actor, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS))
    }

    /**
     * No encerramento, com a OS travada e antes do material (OS → peças → materiais): devolve ao estoque as peças recebidas
     * que ainda esperam na etapa ([StockParts.leftovers]), na etapa de onde vieram, pelo custo da reserva, e lança na pronta a
     * sobra do lote ([leftovers], peça → quantidade; A2-26 (2)). A chave de cada devolução sai da OS e do movimento que
     * reservou a peça; a da sobra, da OS e da peça.
     */
    fun giveBack(group: GroupId, plant: PlantId, order: ProductionOrder, leftovers: Map<UUID, Long>, actor: Actor) {
        val left = leftovers.map { (part, quantity) ->
            StockedParts(UUID.nameUUIDFromBytes("leftover:${order.id}:$part".toByteArray()), order.id, part, null, quantity.toInt(), null)
        }
        entries.giveBack(group, plant, returned(group, plant, order), actor, left)
    }

    /** As peças recebidas que ainda esperam na etapa; sem peças do estoque, nem lê os apontamentos. */
    private fun returned(group: GroupId, plant: PlantId, order: ProductionOrder): List<StockedParts> {
        if (order.stockParts.isEmpty()) return emptyList()
        val legacy by lazy { catalog.sheet(group, order.productId, order.version).pieces.map { it.partId } }
        return StockParts.leftovers(order, reports.forOrder(plant, order.id, emptyMap())).map { (part, quantity) ->
            val id = UUID.nameUUIDFromBytes("giveBack:${order.id}:${part.movementId}".toByteArray())
            StockedParts(id, order.id, order.partOf(part.pieceIndex) { legacy }, StockParts.stage(order, part), quantity, part.unitCost)
        }
    }
}
