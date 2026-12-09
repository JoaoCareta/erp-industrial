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
import erp.production.api.OrderView
import erp.production.api.PartReversals
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
import erp.stock.api.MaterialBalances
import erp.stock.api.PartStock
import erp.stock.api.Separation
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class AssemblyOrder(val orderId: UUID, val orderNumber: Long, val remaining: Int, val separations: List<Separation>)

/** Separação de peças livres para as OS de montagem liberadas. */
@Service
class SeparationService(
    private val orders: ProductionOrders,
    private val sheets: ProductionCatalog,
    private val partStock: PartStock,
    private val assembly: AssemblyStock,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun choices(plant: PlantId, product: UUID, version: Int): List<AssemblyOrder> {
        val open = orders.assemblyChoices(plant, product, version)
        val ids = open.map { it.id }
        val selections = assembly.forOrders(plant, ids)
        val received = orders.receivedKits(plant, ids)
        return open.map { order ->
            val rows = selections[order.id].orEmpty()
            AssemblyOrder(order.id, order.number, AssemblyRules.remaining(order.quantity, received.getValue(order.id), rows), rows)
        }
    }

    /** O bloqueio da OS precede o das peças; o saldo livre é conferido depois de bloquear todas as peças do kit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun separate(group: GroupId, plant: PlantId, id: UUID, key: UUID, kits: Int, actor: Actor): Separation {
        val order = orders.lock(plant, id)
        val selections = assembly.forOrder(plant, id)
        selections.firstOrNull { it.id == key }?.let { return AssemblyRules.replayed(it, kits) }
        AssemblyRules.requireSeparable(order, orders.receivedKits(plant, id), selections, kits)
        val parts = parts(group, order)
        assembly.lockParts(plant, parts.keys)
        val kit = parts.entries.mapIndexed { index, (part, perKit) -> KitPart(part, order.pieces[index].name, perKit) }
        AssemblyRules.requireFree(kits, kit, partStock.balances(group, plant, parts.keys))
        return assembly.create(plant, id, key, kits, parts, actor).also { events.publishEvent(KitsSeparated(plant, id, kits)) }
    }

    /** A peça de cada linha da OS, por kit; a OS antiga sem a peça gravada a lê da ficha publicada. */
    private fun parts(group: GroupId, order: OrderView): Map<UUID, Int> {
        val legacy by lazy { sheets.sheet(group, order.productId, order.version).pieces }
        return order.pieces.mapIndexed { index, piece -> (piece.partId ?: checkNotNull(legacy[index].partId)) to piece.perKit }.toMap()
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(plant: PlantId, id: UUID, key: UUID, actor: Actor): Separation {
        orders.lock(plant, id)
        val row = assembly.forOrder(plant, id).find { it.id == key } ?: notFound("Separação ausente nesta OS")
        if (!row.cancelled) {
            assembly.cancel(plant, id, key, actor)
            audit.record(actor, AuditedOperation.SEPARATION_CANCEL, "$plant/$id/$key", "${row.quantity} kits")
            events.publishEvent(SeparationCancelled(plant, id))
        }
        return row.copy(cancelled = true)
    }
}

/** O estorno de um apontamento da Produção que tira peças das concluídas (Economia). */
@Component
class PartReversalCheck(private val partStock: PartStock, private val assembly: AssemblyStock) : PartReversals {
    /** Roda na transação do estorno, que já travou a OS: trava as peças como a [SeparationService.separate] antes de ler. */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun requireFree(group: GroupId, plant: PlantId, parts: Map<UUID, Long>) {
        assembly.lockParts(plant, parts.keys)
        AssemblyRules.requireReversible(parts, partStock.balances(group, plant, parts.keys))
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
        val rows = windows.between(group, plant, start, end, material).rows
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
