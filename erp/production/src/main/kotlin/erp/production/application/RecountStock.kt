package erp.production.application

import erp.production.domain.KitRecount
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
 * O que a recontagem mexe na conferência e no estoque de acabados. Roda na transação dela, com a OS travada e, antes do saldo, o
 * produto e, no kit, os produtos dele ([lock]), na mesma ordem da conferência ([KitEntries.lock]).
 */
@Component
class RecountStock(
    private val receipts: KitReceiptRepository,
    private val finished: FinishedStock,
    private val assembly: AssemblyStock,
    private val reports: StageReports,
) {
    fun lines(plant: PlantId, id: UUID): List<ReceiptRevision> = receipts.lines(plant, id)

    fun lock(plant: PlantId, order: ProductionOrder) = finished.lock(plant, order.finishedProducts())

    fun balance(plant: PlantId, order: ProductionOrder): KitBalance = finished.balance(plant, order.productId)

    /** A resolução: o que a divergência retinha sai do saldo, e a conferência passa ao contado. */
    fun settle(plant: PlantId, order: ProductionOrder, recount: KitRecount) {
        finished.settle(plant, order.productId, recount.removed())
        revise(plant, order, recount)
    }

    /** A retenção da divergência que nunca mexeu no saldo volta. */
    fun release(plant: PlantId, order: ProductionOrder, recount: KitRecount) = finished.hold(plant, order.productId, -recount.removed())

    /** A redução que o disponível não absorve fica retida até a resolução; o resto se aplica de imediato. */
    fun book(plant: PlantId, order: ProductionOrder, recount: KitRecount) {
        if (recount.state == RecountState.PENDING) return finished.hold(plant, order.productId, recount.removed())
        val product = order.productId
        if (recount.adds()) finished.receive(plant, product, recount.delta) else finished.withdraw(plant, product, recount.removed())
        revise(plant, order, recount)
    }

    /** O acréscimo da recontagem só vai às separações com os kits delas que já passaram pela 1ª etapa do produto (R2-07). */
    private fun revise(plant: PlantId, order: ProductionOrder, recount: KitRecount) {
        val separated = SeparatedKits.checkable(assembly.separated(plant, order), reports.forOrder(plant, order.id), recount.delta)
        assembly.receive(plant, order.id, recount.receiptId, recount.counted, separated)
        receipts.revise(plant, order.id, recount.receiptId, recount.counted)
    }
}
