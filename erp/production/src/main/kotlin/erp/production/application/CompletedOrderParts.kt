package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetVersion
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderStatus
import erp.production.api.SeparableOrder
import erp.production.domain.HeldLine
import erp.production.domain.OrderInWork
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.StepTotal
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.CompletedParts
import erp.stock.api.OrderParts
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * As [completed], as [assembled], as que cada OS guarda ([holders], pelo número dela) e as [separated] de cada peça, juntas; a
 * que falta num dos mapas conta zero.
 */
private fun orderParts(
    completed: Map<UUID, Long>,
    assembled: Map<UUID, Long>,
    holders: Map<UUID, Map<Long, Long>>,
    separated: Map<UUID, Long>,
): Map<UUID, OrderParts> = (completed.keys + assembled.keys + holders.keys + separated.keys).associateWith {
    OrderParts(completed.getOrDefault(it, 0), assembled.getOrDefault(it, 0), holders[it].orEmpty(), separated.getOrDefault(it, 0))
}

/**
 * As OS de kits com o que as peças delas leem: o avanço, os kits que levam as peças do roteiro (com os mandados a terceiros na
 * remessa por kit, R1-07) e a peça de cada linha.
 */
private class Lots(
    val orders: List<OrderInWork>,
    val progress: Map<UUID, List<StepTotal>>,
    val kits: Map<UUID, Long>,
    val partsOf: (ProductionOrder) -> List<UUID?>,
) {
    fun held() = ProductionOrder.heldParts(orders, progress, kits, partsOf)

    /** Quantas de cada peça cada OS guarda, pelo número dela; a que não guarda nenhuma fica de fora. */
    fun holders(): Map<UUID, Map<Long, Long>> {
        val numbers = orders.associate { it.order.id to it.order.number }
        return held().flatMap { (id, parts) ->
            parts.filterValues { it > 0 }.map { (part, kept) -> part to (numbers.getValue(id) to kept) }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, kept) -> kept.toMap() }
    }

    /** As linhas em que cada OS aberta guarda a peça [part] ([ProductionOrder.heldLines]). */
    fun lines(part: UUID): Map<UUID, List<HeldLine>> = orders.filter { it.order.status == OrderStatus.RELEASED }.associate { work ->
        work.order.id to ProductionOrder.heldLines(work, progress, kits, partsOf).filter { it.partId == part && it.quantity > 0 }
    }.filterValues { it.isNotEmpty() }

    /** A sobra do lote da OS [id] ([ProductionOrder.leftoverParts]); a OS sem peça concluída nem recebida não tem sobra. */
    fun leftovers(id: UUID) = orders.find { it.order.id == id }
        ?.let { ProductionOrder.leftoverParts(it, progress, kits, partsOf) }.orEmpty()
}

/** As peças das OS de kits para o Estoque: as concluídas, as montadas, as que a OS guarda e as que sobram no encerramento. */
@Service
class CompletedOrderParts(
    private val orders: OrderRepository,
    private val reports: StageReports,
    private val receipts: KitReceiptRepository,
    private val catalog: ProductionCatalog,
    private val external: ExternalKitBacklog,
    private val progress: OrderProgress,
) : CompletedParts {
    /**
     * As peças das OS de kits ([OrderParts]): as concluídas ([ProductionOrder.completedParts]) e as que os kits montaram
     * ([ProductionOrder.assembledParts]), com os kits do roteiro de cada OS, conferidos ou, com roteiro do produto, tomados pela
     * 1ª etapa dele ([ReceiptPolicy.routed]), e as que as OS abertas guardam ([ProductionOrder.heldParts]).
     * Uma peça de montagem entra na última etapa; a OS de intermediário abastece só o material na conferência.
     */
    override fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts> {
        val lots = lots(group, plant)
        return orderParts(
            ProductionOrder.completedParts(lots.orders.map { it.order }, lots.progress, lots.partsOf),
            ProductionOrder.assembledParts(lots.orders, lots.progress, lots.kits, lots.partsOf),
            lots.holders(),
            ProductionOrder.separatedParts(lots.orders, lots.progress, lots.partsOf),
        )
    }

    /**
     * As peças que cada OS guarda e, na OS liberada, os kits que a separação ainda leva a ela ([SeparatedKits.room]), com as
     * etapas feitas por terceiros (R1-07).
     */
    fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder> {
        val lots = lots(group, plant)
        val held = lots.held()
        val reported = reports.forOpenOrders(plant)
        return lots.orders.filter { it.order.status == OrderStatus.RELEASED }.associate { work ->
            val id = work.order.id
            val parts = held.getOrDefault(id, emptyMap())
            id to SeparableOrder(parts, SeparatedKits.room(work, reported[id].orEmpty(), parts))
        }
    }

    /** As linhas em que cada OS aberta guarda a peça [part]: a perda dela no estoque sai dessas OS. */
    fun lines(group: GroupId, plant: PlantId, part: UUID): Map<UUID, List<HeldLine>> = lots(group, plant).lines(part)

    /** As peças que a OS [id] guarda, por peça cadastrada: o estorno do apontamento dela as conta com as livres. */
    fun held(group: GroupId, plant: PlantId, id: UUID): Map<UUID, Long> = lots(group, plant).held()[id].orEmpty()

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
        val advance = (steps + PartnerWork.progress(partner)).groupBy { it.order }
        val holding = open.filter { it.stockParts.isNotEmpty() }.map { it.id }
        val reported = orders.assemblyOrders(plant, advance.keys + received.keys + holding + partner.keys)
        val legacy = catalog.sheets(group, reported.filter { it.lacksPartIds() }.map { SheetVersion(it.productId, it.version) }.toSet())
            .associateBy { SheetVersion(it.product.productId, it.product.version) }
        val partsOf = { order: ProductionOrder -> legacy.getValue(SheetVersion(order.productId, order.version)).pieces.map { it.partId } }
        val inWork = progress.orders(plant, reported, partner)
        val returned = external.returnedKits(plant, reported.map { it.id })
        return Lots(inWork, advance, ReceiptPolicy.routed(inWork, received, returned, advance), partsOf)
    }
}
