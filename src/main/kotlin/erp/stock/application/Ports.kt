package erp.stock.application

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.stock.api.AssemblyEffect
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalUse
import erp.stock.api.KitBalance
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.ReservationRelease
import erp.stock.api.Separation
import erp.stock.domain.InternalLot
import erp.stock.domain.StockAccount
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

data class NewMovement(
    val plant: String,
    val material: UUID,
    val request: UUID,
    val kind: MovementKind,
    val quantity: BigDecimal,
    val actor: Actor,
    val source: UUID? = null,
    val order: UUID? = null,
    val report: UUID? = null,
    val occurredAt: LocalDateTime? = null,
)

interface MaterialAccounts {
    fun find(plant: String, material: UUID): StockAccount?

    fun all(plant: String): List<StockAccount>

    /** Cria a conta na primeira movimentação, sem alterar o código e a unidade de uma conta existente. */
    fun open(plant: String, reference: MaterialReference)

    /** Bloqueia a conta; serializa todos os lançamentos do material na fábrica. */
    fun lock(plant: String, material: UUID): StockAccount?

    fun movements(plant: String, material: UUID): List<Movement>

    fun releases(plant: String, material: UUID): List<ReservationRelease>

    fun reserved(plant: String, material: UUID): BigDecimal

    fun physical(plant: String, material: UUID): BigDecimal

    fun requestUsedByOtherMaterial(plant: String, request: UUID, material: UUID): Boolean

    fun reversedSources(plant: String): Set<UUID>

    fun append(movement: NewMovement)
}

data class LedgerTotals(val physical: BigDecimal, val consumed: BigDecimal, val firstConsumptionAt: Instant?)

interface MaterialWindows {
    fun totals(plant: String, start: Instant, end: Instant): Map<UUID, LedgerTotals>

    fun reservedByMaterial(plant: String): Map<UUID, BigDecimal>
}

interface Reservations {
    fun insert(plant: String, material: UUID, order: UUID, quantity: BigDecimal)

    /** Falso quando a reserva da OS não cobre a quantidade. */
    fun consume(plant: String, material: UUID, order: UUID, quantity: BigDecimal): Boolean

    fun relinquishRemaining(plant: String, material: UUID, order: UUID)
}

interface InternalLots {
    fun receipts(plant: String, order: UUID): List<InternalReceipt>

    fun available(plant: String, material: UUID): BigDecimal

    fun record(
        plant: String,
        order: UUID,
        request: UUID,
        material: MaterialReference,
        quantity: Int,
        lost: Int,
        movement: UUID?,
        actor: Actor,
        actorName: String,
        at: LocalDateTime,
    )

    fun remaining(plant: String, material: UUID): List<InternalLot>

    fun link(plant: String, receipt: UUID, consumption: UUID, quantity: BigDecimal)

    fun consumptions(plant: String, order: UUID): List<InternalUse>
}

interface FinishedAccounts {
    fun balance(plant: String, product: UUID): KitBalance?

    /** Produtos com conta de acabados na fábrica, ou só [product] quando informado. */
    fun products(plant: String, product: UUID?): Set<UUID>

    fun lock(plant: String, product: UUID)

    fun addProduced(plant: String, product: UUID, quantity: Int)

    fun adjust(plant: String, product: UUID, delta: Int, disputedChange: Int)

    /** Falso quando o disponível não cobre a reserva. */
    fun reserveSale(plant: String, product: UUID, quantity: Int): Boolean

    /** Falso quando a reserva ou o físico não cobrem a expedição. */
    fun dispatchSale(plant: String, product: UUID, quantity: Int): Boolean

    fun cancelSale(plant: String, product: UUID, quantity: Int)

    fun inspectReturn(plant: String, product: UUID, good: Int)

    /** Falso quando o inventário inicial já foi registrado. */
    fun open(plant: String, product: UUID, request: UUID, quantity: Int, actor: Actor): Boolean

    fun openedWith(plant: String, product: UUID, request: UUID, quantity: Int): Boolean
}

interface Separations {
    fun effects(plant: String): Map<UUID, AssemblyEffect>

    fun forOrders(plant: String, orders: Collection<UUID>): Map<UUID, List<Separation>>

    fun touchParts(plant: String, parts: List<UUID>)

    fun insert(plant: String, order: UUID, key: UUID, quantity: Int, parts: Map<UUID, Int>, actor: Actor)

    fun cancel(plant: String, order: UUID, key: UUID, actor: Actor)

    fun cancelAll(plant: String, order: UUID)

    fun assigned(plant: String, order: UUID, receipt: UUID): Map<UUID, Int>

    fun assign(plant: String, order: UUID, separation: UUID, receipt: UUID, quantity: Int)
}
