package erp.production.application

import erp.production.domain.LostParts
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.HeldLoss
import erp.stock.api.production.HeldParts
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** As peças que as OS abertas guardam e quebram no estoque ([LostParts]): o Estoque lança a perda, e a OS passa a guardar menos. */
@Service
class HeldOrderParts(
    private val orders: OrderRepository,
    private val stockParts: StockPartOrders,
    private val completed: CompletedOrderParts,
) : HeldParts {
    @Transactional(propagation = MANDATORY)
    override fun lock(plant: PlantId, order: UUID?, origin: UUID?): List<UUID> {
        val undone = origin?.let { LostParts.undone(orders.released(plant), it, it).keys }.orEmpty()
        return stockParts.lockReleased(plant, undone + listOfNotNull(order)).map { it.id }
    }

    /** As linhas são lidas com a OS e a peça já travadas. */
    @Transactional(propagation = MANDATORY)
    override fun lose(group: GroupId, plant: PlantId, loss: HeldLoss) {
        val lines = completed.lines(group, plant, loss.partId)[loss.orderId].orEmpty()
        stockParts.lose(plant, mapOf(loss.orderId to LostParts.share(loss, lines)))
    }

    @Transactional(propagation = MANDATORY)
    override fun restore(plant: PlantId, loss: UUID, reversal: UUID, orders: List<UUID>): Map<UUID, Int> {
        if (orders.isEmpty()) return emptyMap()
        val back = LostParts.undone(this.orders.orders(plant, orders), loss, reversal)
        stockParts.lose(plant, back)
        return LostParts.quantities(back)
    }
}
