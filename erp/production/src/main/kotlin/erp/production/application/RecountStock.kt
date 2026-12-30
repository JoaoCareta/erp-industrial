package erp.production.application

import erp.production.domain.KitRecount
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.SeparatedKits
import erp.production.domain.finishedProducts
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * O que a recontagem mexe na conferência e no estoque de acabados. Roda na transação dela, com a OS travada e, antes do saldo, as
 * peças da OS já somada no total das encerradas ([SettledParts]), o produto e, no kit, os produtos dele ([lock]), na mesma ordem da
 * conferência ([KitEntries.lock]).
 */
@Component
class RecountStock(
    private val receipts: KitReceiptRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val reports: StageReports,
    private val settled: SettledParts,
) {
    fun lines(plant: PlantId, id: UUID): List<ReceiptRevision> = receipts.lines(plant, id)

    fun lock(plant: PlantId, order: ProductionOrder) {
        if (order.partsSettledAt != null) settled.lock(plant, order)
        finished.lock(plant, order.finishedProducts())
    }

    fun balance(plant: PlantId, order: ProductionOrder): KitBalance = finished.balance(plant, order.productId)

    /** A resolução: o que a divergência retinha sai do saldo, e a conferência passa ao contado. */
    fun settle(plant: PlantId, work: OrderInWork, recount: KitRecount) {
        finished.settle(plant, work.order.productId, recount.removed())
        revise(plant, work, recount)
    }

    /** A retenção da divergência que nunca mexeu no saldo volta. */
    fun release(plant: PlantId, order: ProductionOrder, recount: KitRecount) = finished.hold(plant, order.productId, -recount.removed())

    /** A redução que o disponível não absorve fica retida até a resolução; o resto se aplica de imediato. */
    fun book(plant: PlantId, work: OrderInWork, recount: KitRecount) {
        val product = work.order.productId
        if (recount.state == RecountState.PENDING) return finished.hold(plant, product, recount.removed())
        if (recount.adds()) finished.receive(plant, product, recount.delta) else finished.withdraw(plant, product, recount.removed())
        revise(plant, work, recount)
    }

    /**
     * O acréscimo da recontagem só vai às separações com os kits delas que já passaram pela 1ª etapa do produto (R2-07). Na OS
     * encerrada, o total das peças anda junto ([SettledParts.revise]).
     */
    private fun revise(plant: PlantId, work: OrderInWork, recount: KitRecount) {
        val id = work.order.id
        val separated = SeparatedKits.checkable(work, reports.forOrder(plant, id), recount.delta)
        settled.revise(plant, id) {
            assembly.receive(plant, id, recount.receiptId, recount.counted, separated)
            receipts.revise(plant, id, recount.receiptId, recount.counted)
        }
    }
}
