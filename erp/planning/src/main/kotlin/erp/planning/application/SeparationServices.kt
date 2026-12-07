package erp.planning.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantDirectory
import erp.engineering.api.ProductionCatalog
import erp.planning.api.KitsSeparated
import erp.planning.api.SeparationCancelled
import erp.production.api.OrderStatus
import erp.production.api.ProductionOrders
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.notFound
import erp.stock.api.AssemblyStock
import erp.stock.api.MaterialBalances
import erp.stock.api.Separation
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class AssemblyOrder(val orderId: UUID, val orderNumber: Long, val remaining: Int, val separations: List<Separation>)

/** Kits da OS ainda sem conferência nem separação ativa. */
private fun remaining(ordered: Int, received: Int, separations: List<Separation>) =
    ordered - received - separations.filterNot { it.cancelled }.sumOf { it.quantity - it.consumed }

/** Separação de peças livres para as OS de montagem liberadas. */
@Service
class SeparationService(
    private val orders: ProductionOrders,
    private val sheets: ProductionCatalog,
    private val planning: PartPlanning,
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
            AssemblyOrder(order.id, order.number, remaining(order.quantity, received.getValue(order.id), rows), rows)
        }
    }

    /** O bloqueio da OS precede o das peças; o saldo livre é conferido depois de bloquear todas as peças do kit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun separate(group: GroupId, plant: PlantId, id: UUID, key: UUID, kits: Int, actor: Actor): Separation {
        val order = orders.lock(plant, id)
        val selections = assembly.forOrder(plant, id)
        selections.firstOrNull { it.id == key }?.let {
            ensureNoConflict(it.quantity == kits) { "Chave já utilizada para outra quantidade" }
            return it
        }
        val received = orders.receivedKits(plant, id)
        ensureNoConflict(
            order.status == OrderStatus.RELEASED && order.output == null && kits <= remaining(order.quantity, received, selections),
        ) {
            "Confira o saldo a separar da OS"
        }
        val legacy by lazy { sheets.sheet(group, order.productId, order.version).pieces }
        val parts = order.pieces.mapIndexed { index, piece -> (piece.partId ?: checkNotNull(legacy[index].partId)) to piece.perKit }.toMap()
        assembly.lockParts(plant, parts.keys)
        val balances = planning.balances(group, plant, parts.keys)
        parts.entries.forEachIndexed { index, (part, perKit) ->
            ensureNoConflict((balances[part]?.free ?: 0) >= kits.toLong() * perKit) {
                "Saldo livre insuficiente para ${order.pieces[index].name}"
            }
        }
        return assembly.create(plant, id, key, kits, parts, actor).also { events.publishEvent(KitsSeparated(plant, id, kits)) }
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

data class Restock(
    val id: UUID,
    val name: String,
    val unit: String,
    val physical: String,
    val available: String,
    val consumed: String,
    val reorder: Boolean,
)

/**
 * Reposição de um material: compara o saldo físico ou disponível com o consumo do período ou com um limite informado.
 * Sem fuso informado, os dias do período são os do calendário da fábrica, como no Painel.
 */
@Service
class Replenishment(private val windows: MaterialBalances, private val directory: PlantDirectory) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun check(
        group: GroupId,
        plant: PlantId,
        material: UUID,
        period: ClosedRange<LocalDate>,
        offset: ZoneId?,
        useAvailable: Boolean,
        threshold: BigDecimal?,
    ): Restock {
        val zone = offset ?: directory.timeZone(plant)
        // P5.1: o consumo do período é somado no banco; a janela (início, fim] recua 1 µs para incluir os dois dias inteiros.
        val start = period.start.atStartOfDay(zone).toInstant().minusNanos(1_000)
        val end = period.endInclusive.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1_000)
        val rows = windows.between(group, plant, start, end).rows
        // throw direto: o JaCoCo não marca como executada a linha cuja chamada lança a exceção (notFound).
        val balance = rows.singleOrNull { it.materialId == material } ?: throw DomainError.NotFound("Material ausente nesta fábrica")
        val used = balance.consumed.toBigDecimal()
        val compared = if (useAvailable) balance.available else balance.physical
        return Restock(
            material,
            balance.name,
            balance.unit,
            balance.physical,
            balance.available,
            used.toPlainString(),
            compared.toBigDecimal() <= (threshold ?: used),
        )
    }
}
