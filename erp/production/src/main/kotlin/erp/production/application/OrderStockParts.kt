package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.production.domain.OrderInWork
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.StockParts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StockPart
import erp.stock.api.production.StockedParts
import org.springframework.stereotype.Service
import java.util.UUID

/** As peças do estoque que a OS pede ao ser liberada e devolve ao ser encerrada ([StockParts]). */
@Service
class OrderStockParts(
    private val stockParts: StockPartOrders,
    private val reports: StageReports,
    private val entries: PartStockEntries,
    private val catalog: ProductionCatalog,
    private val boxes: StockPartBoxes,
) {
    /**
     * Na liberação, com a OS travada e antes do material (OS → peças → materiais): a OS pede do estoque da pronta até a primeira
     * etapa ([PartNeeds.everyStage]) e grava as peças recebidas, que devolve; quem libera reserva o material já líquido.
     */
    fun atRelease(group: GroupId, plant: PlantId, order: ProductionOrder, actor: Actor): List<StockPart> {
        val parts = entries.offer(group, plant, PartNeeds.unstarted(order, PartNeeds::everyStage), actor)[order.id].orEmpty()
        if (parts.isNotEmpty()) stockParts.add(plant, mapOf(order.id to parts))
        return parts
    }

    /** As peças que [atRelease] daria agora à OS em rascunho [order], sem reservar nem gravar: a prévia da liberação. */
    fun preview(group: GroupId, plant: PlantId, order: ProductionOrder): List<StockPart> =
        entries.offerable(group, plant, PartNeeds.unstarted(order, PartNeeds::everyStage))[order.id].orEmpty()

    /** A caixa dos kits que as [fresh] completam ao chegar à OS [order], ainda sem apontamento ([StockPartBoxes]). */
    fun debitBox(group: GroupId, plant: PlantId, order: ProductionOrder, fresh: List<StockPart>, actor: Actor) =
        boxes.debit(group, plant, StockParts.completing(mapOf(order to fresh)), { emptyMap() }, actor)

    /**
     * No encerramento, com a OS travada e antes do material (OS → peças → materiais): devolve ao estoque as peças recebidas
     * que ainda esperam na etapa ([StockParts.leftovers]), na etapa de onde vieram, pelo custo da reserva, lança na pronta a
     * sobra do lote ([leftovers], peça → quantidade) e cancela as separações em aberto. A chave de cada devolução sai da OS e do
     * movimento que reservou a peça; a da sobra, da OS e da peça.
     */
    fun giveBack(group: GroupId, plant: PlantId, work: OrderInWork, leftovers: Map<UUID, Long>, actor: Actor) {
        val order = work.order
        val left = leftovers.map { (part, quantity) ->
            StockedParts(UUID.nameUUIDFromBytes("leftover:${order.id}:$part".toByteArray()), order.id, part, null, quantity.toInt(), null)
        }
        entries.giveBack(group, plant, order.id, returned(group, plant, work), left, actor)
    }

    /** As peças recebidas que ainda esperam na etapa; sem peças do estoque, nem lê os apontamentos. */
    private fun returned(group: GroupId, plant: PlantId, work: OrderInWork): List<StockedParts> {
        val order = work.order
        if (order.stockParts.isEmpty()) return emptyList()
        val legacy by lazy { catalog.sheet(group, order.productId, order.version).pieces.map { it.partId } }
        return StockParts.leftovers(work, reports.forOrder(plant, order.id, emptyMap())).map { (part, quantity) ->
            val id = UUID.nameUUIDFromBytes("giveBack:${order.id}:${part.movementId}".toByteArray())
            StockedParts(id, order.id, order.partOf(part.pieceIndex) { legacy }, StockParts.stage(order, part), quantity, part.unitCost)
        }
    }
}
