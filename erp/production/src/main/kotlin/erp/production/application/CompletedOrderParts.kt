package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetVersion
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderStatus
import erp.production.api.SeparableOrder
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.StepTotal
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.CompletedParts
import erp.stock.api.OrderParts
import erp.stock.api.Separation
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * As [completed], as [assembled], as [held] (por OS) e as [separated] de cada peça, juntas; a que falta num dos mapas conta
 * zero.
 */
private fun orderParts(
    completed: Map<UUID, Long>,
    assembled: Map<UUID, Long>,
    held: Map<UUID, Map<UUID, Long>>,
    separated: Map<UUID, Long>,
): Map<UUID, OrderParts> {
    val holding = held.values.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { (_, amounts) -> amounts.sum() }
    return (completed.keys + assembled.keys + holding.keys + separated.keys).associateWith {
        OrderParts(completed.getOrDefault(it, 0), assembled.getOrDefault(it, 0), holding.getOrDefault(it, 0), separated.getOrDefault(it, 0))
    }
}

/**
 * As OS de kits com o que as peças delas leem: o avanço, os kits que levam as peças do roteiro (com os mandados a terceiros na
 * remessa por kit, R1-07), as separações e a peça de cada linha.
 */
private class Lots(
    val orders: List<ProductionOrder>,
    val progress: Map<UUID, List<StepTotal>>,
    val kits: Map<UUID, Long>,
    val separations: Map<UUID, List<Separation>>,
    val partsOf: (ProductionOrder) -> List<UUID?>,
) {
    fun held() = ProductionOrder.heldParts(orders, progress, kits, separations, partsOf)

    /** A sobra do lote da OS [id] ([ProductionOrder.leftoverParts]); a OS sem peça concluída nem recebida não tem sobra. */
    fun leftovers(id: UUID) = orders.find { it.id == id }
        ?.let { ProductionOrder.leftoverParts(it, progress, kits, separations.getOrDefault(id, emptyList()), partsOf) }.orEmpty()
}

/** As peças das OS de kits para o Estoque: as concluídas, as montadas, as que a OS guarda e as que sobram no encerramento. */
@Service
class CompletedOrderParts(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val catalog: ProductionCatalog,
    private val external: ExternalKitBacklog,
    private val assembly: AssemblyStock,
) : CompletedParts {
    /**
     * As peças das OS de kits ([OrderParts]): as concluídas ([ProductionOrder.completedParts]) e as que os kits montaram
     * ([ProductionOrder.assembledParts]), com os kits do roteiro de cada OS, conferidos ou, com roteiro do produto, tomados pela
     * 1ª etapa dele ([ReceiptPolicy.routed]), e as prontas do estoque que as OS abertas guardam ([ProductionOrder.heldParts]).
     * Uma peça de montagem entra na última etapa; a OS de intermediário abastece só o material na conferência.
     */
    override fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts> {
        val lots = lots(group, plant)
        return orderParts(
            ProductionOrder.completedParts(lots.orders, lots.progress, lots.partsOf),
            ProductionOrder.assembledParts(lots.orders, lots.progress, lots.kits, lots.separations, lots.partsOf),
            lots.held(),
            ProductionOrder.separatedParts(lots.orders, lots.progress, lots.separations, lots.partsOf),
        )
    }

    /**
     * As prontas que cada OS guarda e, na OS liberada, os kits que a separação ainda leva a ela ([SeparatedKits.room]), com as
     * etapas feitas por terceiros (R1-07).
     */
    fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder> {
        val lots = lots(group, plant)
        val held = lots.held()
        val reported = reports.forOpenOrders(plant)
        return external.routed(plant, lots.orders.filter { it.status == OrderStatus.RELEASED }).associate { order ->
            val parts = held.getOrDefault(order.id, emptyMap())
            val separated = order.withSeparations(lots.separations[order.id].orEmpty())
            order.id to SeparableOrder(parts, SeparatedKits.room(separated, reported[order.id].orEmpty(), parts))
        }
    }

    /** O que sobra do lote da OS [id] ao encerrá-la, por peça cadastrada (A2-26 (2)): vira "Sobra da OS" no estoque. */
    fun leftovers(group: GroupId, plant: PlantId, id: UUID): Map<UUID, Long> = lots(group, plant).leftovers(id)

    /**
     * O avanço das OS de kits, com as devolvidas de terceiros como concluídas na etapa delas (R1-07): na última etapa, contam
     * como produzidas e os kits as usam. Terceiros é lido pelas OS abertas e pelas que já têm apontamento ou conferência.
     */
    private fun lots(group: GroupId, plant: PlantId): Lots {
        val steps = reports.assemblyProgress(plant)
        val received = receipts.received(plant)
        val open = orders.released(plant)
        val partner = external.partnerSteps(plant, (steps.map { it.order } + received.keys + open.map { it.id }).toSet())
        val progress = (steps + PartnerWork.progress(partner)).groupBy { it.order }
        val holding = open.filter { it.stockParts.isNotEmpty() }.map { it.id }
        val sent = PartnerWork.sentKits(partner)
        val reported = orders.assemblyOrders(plant, progress.keys + received.keys + holding + sent.keys)
            .map { it.withPartners(partner[it.id].orEmpty()) }
        val legacy = catalog.sheets(group, reported.filter { it.lacksPartIds() }.map { SheetVersion(it.productId, it.version) }.toSet())
            .associateBy { SheetVersion(it.product.productId, it.product.version) }
        val partsOf = { order: ProductionOrder -> legacy.getValue(SheetVersion(order.productId, order.version)).pieces.map { it.partId } }
        val ids = reported.map { it.id }
        val separations = assembly.forOrders(plant, ids)
        val returned = external.returnedKits(plant, ids)
        val kits = ReceiptPolicy.routed(reported, received, returned, sent, separations, progress)
        return Lots(reported, progress, kits, separations, partsOf)
    }
}
