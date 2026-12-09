package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.production.domain.ProductionOrder
import erp.production.domain.StockParts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.PartDemand
import erp.stock.api.PartStockEntries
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
    private val clock: Clock,
) : PartDemand {
    /**
     * Grava as peças novas na OS, devolve ao livre o material que ela deixa de usar (Decisão 9) e baixa a caixa dos kits que
     * elas completam ([StockParts.directDebit]), pela reserva, com a chave da recepção; a repetição não muda nada.
     */
    @Transactional(propagation = MANDATORY)
    override fun receive(group: GroupId, plant: PlantId, order: UUID, parts: List<StockPart>, actor: Actor) {
        val current = orders.required(plant, order)
        val fresh = StockParts.receivable(current, parts)
        if (fresh.isEmpty()) return
        stockParts.add(plant, order, fresh)
        reservations.reduce(plant, order, StockParts.materialsToRelease(current, fresh))
        val box = StockParts.directDebit(current, reports.forOrder(plant, order, emptyMap()), fresh)
        if (box.isEmpty()) return
        val key = UUID.nameUUIDFromBytes("receive:$order:${fresh.first().movementId}".toByteArray())
        reservations.consume(group, plant, order, key, box, actor, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS))
    }

    /**
     * No encerramento, com a OS travada e antes do material (OS → peças → materiais): devolve ao estoque as peças recebidas
     * que ainda esperam na etapa ([StockParts.leftovers]), na etapa de onde vieram, pelo custo da reserva. A chave de cada
     * devolução sai da OS e do movimento que reservou a peça. Sem peças do estoque, nem lê os apontamentos.
     */
    fun giveBack(group: GroupId, plant: PlantId, order: ProductionOrder, actor: Actor) {
        if (order.stockParts.isEmpty()) return
        val parts = StockParts.leftovers(order, reports.forOrder(plant, order.id, emptyMap()))
        if (parts.isEmpty()) return
        val legacy by lazy { catalog.sheet(group, order.productId, order.version).pieces.map { it.partId } }
        val returned = parts.map { (part, quantity) ->
            val id = UUID.nameUUIDFromBytes("giveBack:${order.id}:${part.movementId}".toByteArray())
            StockedParts(id, order.id, order.partOf(part.pieceIndex) { legacy }, StockParts.stage(order, part), quantity, part.unitCost)
        }
        entries.giveBack(plant, returned, actor)
    }
}
