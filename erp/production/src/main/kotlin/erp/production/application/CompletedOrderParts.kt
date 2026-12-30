package erp.production.application

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.SheetVersion
import erp.production.api.ExternalKitBacklog
import erp.production.api.OrderStatus
import erp.production.api.SeparableOrder
import erp.production.domain.HeldLine
import erp.production.domain.OrderInWork
import erp.production.domain.PartCount
import erp.production.domain.PartnerWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.StepTotal
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.CompletedParts
import erp.stock.api.production.OrderParts
import org.springframework.stereotype.Service
import java.util.UUID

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
    /** As concluídas na última etapa ([ProductionOrder.completedParts]); a OS de intermediário não está entre as [orders]. */
    fun completed() = ProductionOrder.completedParts(orders.map { it.order }, progress, partsOf)

    /** As que os kits do roteiro de cada OS levaram ([ProductionOrder.assembledParts]). */
    fun assembled() = ProductionOrder.assembledParts(orders, progress, kits, partsOf)

    /** As dos kits separados que o roteiro do produto tomou ([ProductionOrder.separatedParts]). */
    fun separated() = ProductionOrder.separatedParts(orders, progress, partsOf)

    /** Tudo o que o Estoque conta de cada peça; a que falta numa das contas vale zero nela. */
    fun orderParts(settled: Map<UUID, PartCount>): Map<UUID, OrderParts> {
        val completed = completed()
        val assembled = assembled()
        val holders = holders()
        val separated = separated()
        return (completed.keys + assembled.keys + holders.keys + separated.keys + settled.keys).associateWith {
            val closed = settled[it] ?: PartCount()
            OrderParts(
                completed.getOrDefault(it, 0) + closed.completed,
                assembled.getOrDefault(it, 0) + closed.assembled,
                holders[it].orEmpty(),
                separated.getOrDefault(it, 0),
            )
        }
    }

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
    private val settled: SettledPartTotals,
) : CompletedParts {
    /**
     * As peças das OS de kits ([OrderParts]): as concluídas ([ProductionOrder.completedParts]) e as que os kits montaram
     * ([ProductionOrder.assembledParts]), com os kits do roteiro de cada OS, conferidos ou, com roteiro do produto, tomados pela
     * 1ª etapa dele ([ReceiptPolicy.routed]), e as que as OS abertas guardam ([ProductionOrder.heldParts]).
     * Uma peça de montagem entra na última etapa; a OS de intermediário abastece só o material na conferência. A OS encerrada
     * entra pelo total gravado ([SettledPartTotals], ADR 0045), sem reler a história dela.
     */
    override fun completed(group: GroupId, plant: PlantId): Map<UUID, OrderParts> =
        lots(group, plant, orders.unsettled(plant), every = false).orderParts(settled.totals(plant))

    /** A conta da OS [order] encerrada, com o que as separações dela usaram ([used]): o que ela soma ao total ([SettledParts]). */
    fun counted(plant: PlantId, order: ProductionOrder, used: Map<UUID, Long>): Map<UUID, PartCount> {
        val lots = lots(groupOf(order), plant, listOf(order))
        return PartCount.of(lots.completed(), lots.assembled(), lots.separated(), used)
    }

    /** As peças cadastradas do roteiro da OS [order]; a de intermediário não tem conta de peças. */
    fun parts(order: ProductionOrder): Set<UUID> {
        if (order.producesIntermediate) return emptySet()
        val old = published(groupOf(order), listOf(order).filter { it.lacksPartIds() }).values.flatten()
        return (order.pieces.map { it.partId } + old).filterNotNullTo(mutableSetOf())
    }

    private fun groupOf(order: ProductionOrder) = checkNotNull(order.groupId) { "OS ${order.id} sem o grupo da fábrica" }

    /**
     * As peças que cada OS guarda e, na OS liberada, os kits que a separação ainda leva a ela ([SeparatedKits.room]), com as
     * etapas feitas por terceiros (R1-07).
     */
    fun separable(group: GroupId, plant: PlantId): Map<UUID, SeparableOrder> {
        val lots = lots(group, plant, orders.released(plant))
        val held = lots.held()
        val reported = reports.forOrders(plant, lots.orders.map { it.order.id })
        return lots.orders.associate { work ->
            val id = work.order.id
            val parts = held.getOrDefault(id, emptyMap())
            id to SeparableOrder(parts, SeparatedKits.room(work, reported[id].orEmpty(), parts))
        }
    }

    /** As linhas em que cada OS aberta guarda a peça [part]: a perda dela no estoque sai dessas OS. */
    fun lines(group: GroupId, plant: PlantId, part: UUID): Map<UUID, List<HeldLine>> =
        lots(group, plant, orders.released(plant)).lines(part)

    /** As peças que a OS [id] guarda, por peça cadastrada: o estorno do apontamento dela as conta com as livres. */
    fun held(group: GroupId, plant: PlantId, id: UUID): Map<UUID, Long> = only(group, plant, id).held()[id].orEmpty()

    /** O que sobra do lote da OS [id] ao encerrá-la, por peça cadastrada (A2-26 (2)): vira "Sobra da OS" no estoque. */
    fun leftovers(group: GroupId, plant: PlantId, id: UUID): Map<UUID, Long> = only(group, plant, id).leftovers(id)

    private fun only(group: GroupId, plant: PlantId, id: UUID) = lots(group, plant, listOf(orders.required(plant, id)))

    /**
     * O avanço das OS de kits entre as [among], com as devolvidas de terceiros como concluídas na etapa delas (R1-07): na última
     * etapa, contam como produzidas e os kits as usam. A OS sem apontamento, conferência, peça do estoque nem terceiro fica de
     * fora. Sem [every], Terceiros é lido só das abertas e das que já têm apontamento ou conferência, que é como as encerradas
     * antes do total gravado sempre contaram.
     */
    private fun lots(group: GroupId, plant: PlantId, among: List<ProductionOrder>, every: Boolean = true): Lots {
        val kits = among.filterNot { it.producesIntermediate }
        val steps = reports.assemblyProgress(plant, kits.map { it.id })
        val received = receipts.received(plant, kits.map { it.id })
        val known = steps.mapTo(HashSet(received.keys)) { it.order }
        val asked = kits.filter { every || it.status == OrderStatus.RELEASED || it.id in known }
        val partner = external.partnerSteps(plant, asked.map { it.id })
        val advance = (steps + PartnerWork.progress(partner)).groupBy { it.order }
        val holding = kits.filter(ProductionOrder::holdsStockParts).map { it.id }
        val working = known + partner.keys + holding
        val inWork = progress.orders(plant, kits.filter { it.id in working }, partner)
        val returned = external.returnedKits(plant, inWork.map { it.order.id })
        return Lots(inWork, advance, ReceiptPolicy.routed(inWork, received, returned, advance), partsOf(group, inWork))
    }

    /** As peças de cada OS que o andamento já traz ([OrderInWork.parts]); só a antiga que ele deixou sem peça lê a ficha aqui. */
    private fun partsOf(group: GroupId, inWork: List<OrderInWork>): (ProductionOrder) -> List<UUID?> {
        val old = published(group, inWork.filter { null in it.parts }.map { it.order })
        val parts = inWork.associate { it.order.id to (old[SheetVersion(it.order.productId, it.order.version)] ?: it.parts) }
        return { order -> parts.getValue(order.id) }
    }

    /** As peças de cada linha das fichas publicadas das [orders]. */
    private fun published(group: GroupId, orders: List<ProductionOrder>): Map<SheetVersion, List<UUID?>> =
        catalog.sheets(group, orders.map { SheetVersion(it.productId, it.version) }.toSet())
            .associate { sheet -> SheetVersion(sheet.product.productId, sheet.product.version) to sheet.pieces.map { it.partId } }
}
