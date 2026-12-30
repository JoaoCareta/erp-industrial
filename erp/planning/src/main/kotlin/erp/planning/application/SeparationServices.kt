package erp.planning.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantDirectory
import erp.engineering.api.ProductionCatalog
import erp.planning.api.KitsSeparated
import erp.planning.api.SeparationCancelled
import erp.planning.domain.AssemblyRules
import erp.planning.domain.KitPart
import erp.planning.domain.RestockQuery
import erp.planning.domain.finishedBalances
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.production.api.SeparableOrder
import erp.production.api.SeparationRoute
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import erp.stock.api.MaterialBalances
import erp.stock.api.PartStock
import erp.stock.api.Separation
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * A OS na separação do Planejamento, com as peças que ela guarda, concluídas nela ou prontas do estoque ([held]): a separação
 * as tira primeiro (R2-06). Os kits a separar ([remaining]) são os que a separação aceita (R2-02).
 */
data class AssemblyOrder(
    val orderId: UUID,
    val orderNumber: Long,
    val remaining: Int,
    val separations: List<Separation>,
    val held: Map<UUID, Long>,
)

/** As OS de montagem que o Planejamento ainda separa. */
@Service
class SeparationChoices(private val orders: ProductionOrders, private val assembly: AssemblyStock, private val items: SeparationItems) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(group: GroupId, plant: PlantId, product: UUID, version: Int): List<AssemblyOrder> {
        val open = orders.assemblyChoices(plant, product, version)
        val ids = open.map { it.id }
        val selections = assembly.forOrders(plant, ids)
        val received = orders.receivedKits(plant, ids)
        val separable = if (open.isEmpty()) emptyMap() else orders.separable(group, plant).filterKeys { it in ids }
        val held = items.held(group, plant, separable)
        return open.map { order ->
            val rows = selections[order.id].orEmpty()
            val known = separable[order.id]
            val remaining = minOf(AssemblyRules.remaining(order.quantity, received.getValue(order.id), rows), known?.room ?: order.quantity)
            AssemblyOrder(order.id, order.number, remaining, rows, held[order.id].orEmpty())
        }
    }
}

/** O que cada kit da separação leva, peças ou produtos acabados, e se o livre de cada um basta. */
@Component
class SeparationItems(private val sheets: ProductionCatalog, private val partStock: PartStock, private val finished: FinishedStock) {
    /** A peça de cada linha da OS, por kit; a OS antiga sem a peça gravada a lê da ficha publicada. */
    fun parts(group: GroupId, order: OrderView): Map<UUID, Int> {
        val legacy by lazy { sheets.sheet(group, order.productId, order.version).pieces }
        return order.pieces.mapIndexed { index, piece -> (piece.partId ?: checkNotNull(legacy[index].partId)) to piece.perKit }.toMap()
    }

    /** Das peças que cada uma das [orders] guarda, as que seguem no estoque ([AssemblyRules.backed]), na lista e na separação. */
    fun held(group: GroupId, plant: PlantId, orders: Map<UUID, SeparableOrder>): Map<UUID, Map<UUID, Long>> {
        val parts = orders.values.flatMapTo(mutableSetOf()) { it.held.keys }
        val balances = if (parts.isEmpty()) emptyMap() else partStock.balances(group, plant, parts)
        return orders.mapValues { (_, order) -> AssemblyRules.backed(order.held, balances) }
    }

    /** As peças já bloqueadas: [kits] kits pedem de cada uma menos que o livre mais as que a OS guarda ([held]). */
    fun requireParts(group: GroupId, plant: PlantId, order: OrderView, parts: Map<UUID, Int>, kits: Int, held: Map<UUID, Long>) {
        val kit = parts.entries.mapIndexed { index, (part, perKit) -> KitPart(part, order.pieces[index].name, perKit) }
        AssemblyRules.requireFree(kits, kit, partStock.balances(group, plant, parts.keys), held, order.number)
    }

    /** Os produtos da OS de kit de produtos, bloqueados em ordem estável antes de conferir o disponível para [kits] kits. */
    fun requireProducts(plant: PlantId, order: OrderView, kits: Int) {
        val lines = order.bundleLines.map { KitPart(it.productId, it.name, it.perBundle) }
        val products = lines.map { it.partId }.toSet()
        finished.lock(plant, products)
        AssemblyRules.requireFree(kits, lines, finishedBalances(finished.balances(plant, products)), emptyMap())
    }
}

/** Separação de peças livres para as OS de montagem liberadas. */
@Service
class SeparationService(
    private val orders: ProductionOrders,
    private val route: SeparationRoute,
    private val items: SeparationItems,
    private val assembly: AssemblyStock,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /**
     * O bloqueio da OS precede o das peças; o saldo livre é conferido depois de bloquear todas as peças do kit. A separação tira
     * primeiro as que a OS guarda, depois as livres, e grava as que tirou da OS (R2-07). Na OS de kit de produtos
     * (ADR 0028), separa os produtos acabados pelo disponível de cada um ([bundled]).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun separate(group: GroupId, plant: PlantId, id: UUID, key: UUID, kits: Int, actor: Actor): Separation {
        val order = orders.lock(plant, id)
        val selections = assembly.forOrder(plant, id)
        selections.firstOrNull { it.id == key }?.let { return AssemblyRules.replayed(it, kits) }
        AssemblyRules.requireSeparable(order, orders.receivedKits(plant, listOf(id)).getValue(id), selections, kits)
        val parts = items.parts(group, order)
        assembly.lockParts(plant, parts.keys)
        val held = items.held(group, plant, orders.separable(group, plant).filterKeys { it == id })[id].orEmpty()
        val fromHeld = AssemblyRules.fromHeld(kits, parts, held)
        val separation = Separation(key, kits, 0, false, route.requireSeparable(plant, id, kits, fromHeld), fromHeld)
        items.requireParts(group, plant, order, parts, kits, held)
        return created(plant, order, separation, parts, actor).also { events.publishEvent(KitsSeparated(plant, id, kits)) }
    }

    /**
     * Grava a [separation]; na OS de kit de produtos (ADR 0028), com os produtos por unidade do kit, que ela tira do disponível
     * de acabados, bloqueados em ordem estável antes de conferir o saldo.
     */
    private fun created(plant: PlantId, order: OrderView, separation: Separation, parts: Map<UUID, Int>, actor: Actor): Separation {
        if (order.bundleLines.isEmpty()) return assembly.create(plant, order.id, separation, parts, actor)
        val products = order.bundleLines.associate { it.productId to it.perBundle }
        items.requireProducts(plant, order, separation.quantity)
        return assembly.createBundle(plant, order.id, separation, products, actor)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(plant: PlantId, id: UUID, key: UUID, actor: Actor): Separation {
        orders.lock(plant, id)
        val row = assembly.forOrder(plant, id).find { it.id == key } ?: notFound("Separação ausente nesta OS")
        if (!row.cancelled) {
            route.requireCancellable(plant, id, key)
            assembly.cancel(plant, id, key, actor)
            audit.record(actor, AuditedOperation.SEPARATION_CANCEL, "$plant/$id/$key", "${row.quantity} unidades")
            events.publishEvent(SeparationCancelled(plant, id))
        }
        return row.copy(cancelled = true)
    }
}

data class Restock(
    val id: UUID,
    val name: String,
    val unit: String,
    val physical: Quantity,
    val available: Quantity,
    val consumed: Quantity,
    val reorder: Boolean,
)

/**
 * Reposição de um material: compara o saldo físico ou disponível com o consumo do período ou com um limite informado.
 * Sem fuso informado, os dias do período são os do calendário da fábrica, como no Painel.
 */
@Service
class Replenishment(private val windows: MaterialBalances, private val directory: PlantDirectory) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun check(group: GroupId, plant: PlantId, material: UUID, query: RestockQuery): Restock {
        // P5.1: o consumo do período é somado no banco, na janela que o pedido define.
        val (start, end) = query.window(query.offset ?: directory.timeZone(plant))
        val rows = windows.between(group, plant, start, end, material)
        val balance = rows.singleOrNull { it.materialId == material } ?: notFound("Material ausente nesta fábrica")
        return Restock(
            material,
            balance.name,
            balance.unit,
            balance.physical,
            balance.available,
            balance.consumed,
            query.needsRestock(balance.physical.value, balance.available.value, balance.consumed.value),
        )
    }
}
