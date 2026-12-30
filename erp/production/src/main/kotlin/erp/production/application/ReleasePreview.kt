package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.production.api.OrderStatus
import erp.production.domain.MaterialAvailability
import erp.production.domain.MaterialNeed
import erp.production.domain.OpenOrder
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AvailableMaterials
import erp.stock.api.FinishedStock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * A prévia da liberação: o necessário, o disponível e a falta de cada material, na OS em rascunho ou antes
 * de criá-la, com a conta da liberação ([OrderRelease.release]): as peças do estoque que a OS receberia agora poupam material
 * e a falta é do que resta; o necessário mostrado continua o da OS inteira, ao lado do poupado. Tudo sai de um instante só: a OS
 * que se encerra no meio passa da história ao total das encerradas (ADR 0045) e, lida em dois instantes, contaria duas vezes.
 */
@Service
class ReleasePreview(
    private val orders: OrderRepository,
    private val catalog: ProductionCatalog,
    private val stock: AvailableMaterials,
    private val stockParts: OrderStockParts,
    private val receipts: ReceiptQuery,
    private val finished: FinishedStock,
) {
    /** A prévia da OS [id]; a já liberada não recebe peças de novo e mostra o necessário inteiro diante do livre. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun availability(group: GroupId, plant: PlantId, id: UUID): List<MaterialAvailability> =
        availability(group, plant, orders.required(plant, id))

    /**
     * A mesma conta antes de criar a OS: [quantity] kits da [version] de [product]. No kit de produtos (ADR 0028), antes dos
     * materiais vêm os produtos prontos que o lote leva.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun availability(group: GroupId, plant: PlantId, product: UUID, version: Int, quantity: Int): List<MaterialAvailability> {
        val order = catalog.sheet(group, product, version).draftOrder(ProductionOrder.lot(quantity))
        return products(plant, order) + availability(group, plant, order)
    }

    private fun products(plant: PlantId, order: ProductionOrder): List<MaterialAvailability> {
        if (!order.bundle) return emptyList()
        val lines = order.bundleLines
        return PartNeeds.products(lines, order.quantity, finished.balances(plant, lines.map { it.productId }))
    }

    /**
     * As OS abertas do produto intermediário [product] que ainda entregam, com quanto: a faixa de falta avisa delas antes de oferecer
     * outra. A em rascunho entrega o lote; a liberada, o que resta a conferir; a que não tem mais nada a conferir fica de fora. A OS de
     * produto acabado, de kit ou não, não abastece material e não entra.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun open(plant: PlantId, product: UUID): List<OpenOrder> {
        val open = orders.open(plant, product).filter { it.producesIntermediate }
        val remaining = receipts.remaining(plant, open.filter { it.status == OrderStatus.RELEASED })
        return open.map { OpenOrder(it.id, it.number, it.quantity, it.status, remaining[it.id] ?: it.quantity) }.filter { it.remaining > 0 }
    }

    private fun availability(group: GroupId, plant: PlantId, order: ProductionOrder): List<MaterialAvailability> {
        val parts = if (order.status == OrderStatus.DRAFT) stockParts.preview(group, plant, order) else emptyList()
        val net = PartNeeds.reservation(order, parts)
        return MaterialNeed.availability(net, stock.available(plant, net.map { it.materialId }))
            .zip(order.materials) { row, full -> row.copy(required = full.required, spared = full.required - row.required) }
    }
}
