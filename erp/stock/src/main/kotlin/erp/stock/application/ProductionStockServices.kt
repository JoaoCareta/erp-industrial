package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict
import erp.stock.api.AssemblyEffect
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import erp.stock.api.InternalProductionStock
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalReceiving
import erp.stock.api.InternalUse
import erp.stock.api.KitBalance
import erp.stock.api.MovementKind
import erp.stock.api.ReservationLine
import erp.stock.api.Separation
import erp.stock.api.StockReservations
import erp.stock.domain.FinishedDebit
import erp.stock.domain.allocateAssembly
import erp.stock.domain.allocateLots
import erp.stock.domain.requireLedgerQuantity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID

/** Reservas por OS. As contas são bloqueadas na mesma ordem estável dos lançamentos físicos. */
@Service
class ReservationService(private val accounts: MaterialAccounts, private val reservations: Reservations, private val lots: InternalLots) :
    StockReservations {
    /** O chamador bloqueou a OS e conferiu que ela ainda é rascunho. */
    @Transactional(propagation = MANDATORY)
    override fun reserve(plant: PlantId, orderId: UUID, lines: List<ReservationLine>) {
        for ((material, unit, quantity) in lines.sortedBy { it.materialId }) {
            requireLedgerQuantity(quantity)
            val account = lockAccount(plant, material)
            ensureNoConflict(unit == account) { "A unidade de medida da ficha difere da unidade do estoque" }
            val available = accounts.physical(plant, material) - accounts.reserved(plant, material)
            ensureNoConflict(quantity <= available) { "Saldo disponível insuficiente para a reserva" }
            reservations.insert(plant, material, orderId, quantity)
        }
    }

    /** A baixa reduz físico e reservado na mesma quantidade e vincula o movimento ao apontamento. */
    @Transactional(propagation = MANDATORY)
    override fun consume(
        plant: PlantId,
        orderId: UUID,
        reportId: UUID,
        materialId: UUID,
        quantity: BigDecimal,
        actor: Actor,
        occurredAt: LocalDateTime,
    ) {
        requireLedgerQuantity(quantity)
        lockAccount(plant, materialId)
        ensureNoConflict(reservations.consume(plant, materialId, orderId, quantity)) { "Saldo reservado insuficiente para esta OS" }
        val movement = UUID.randomUUID()
        accounts.append(
            NewMovement(
                plant, materialId, movement, MovementKind.CONSUMPTION, quantity.negate(), actor,
                order = orderId, report = reportId, occurredAt = occurredAt,
            ),
        )
        for ((receipt, used) in allocateLots(lots.remaining(plant, materialId), Quantity.of(quantity))) {
            lots.link(plant, receipt, movement, used.value)
        }
    }

    @Transactional(propagation = MANDATORY)
    override fun releaseRemaining(plant: PlantId, order: UUID, materials: List<UUID>) {
        for (material in materials.sorted()) {
            lockAccount(plant, material)
            reservations.relinquishRemaining(plant, material, order)
        }
    }

    private fun lockAccount(plant: PlantId, material: UUID): UUID =
        accounts.lock(plant, material)?.unitId ?: conflict("Material sem saldo nesta fábrica")
}

@Service
class FinishedStockService(private val accounts: FinishedAccounts) : FinishedStock {
    override fun balance(plant: PlantId, product: UUID): KitBalance = accounts.balance(plant, product) ?: KitBalance(0, 0, 0)

    override fun balances(plant: PlantId, products: Collection<UUID>): Map<UUID, KitBalance> =
        accounts.balances(plant, products).let { found -> products.associateWith { found[it] ?: KitBalance(0, 0, 0) } }

    @Transactional(propagation = MANDATORY)
    override fun lock(plant: PlantId, product: UUID) = accounts.lock(plant, product)

    @Transactional(propagation = MANDATORY)
    override fun receive(plant: PlantId, product: UUID, quantity: Int) {
        accounts.lock(plant, product)
        accounts.addProduced(plant, product, quantity)
    }

    @Transactional(propagation = MANDATORY)
    override fun adjust(plant: PlantId, product: UUID, delta: Int, disputedChange: Int) =
        accounts.adjust(plant, product, delta, disputedChange)

    @Transactional(propagation = MANDATORY)
    override fun reserveSale(plant: PlantId, product: UUID, quantity: Int) =
        ensureNoConflict(accounts.reserveSale(plant, product, quantity)) { "Saldo de acabados insuficiente" }

    @Transactional(propagation = MANDATORY)
    override fun dispatchSale(plant: PlantId, product: UUID, quantity: Int) =
        ensureNoConflict(accounts.dispatchSale(plant, product, quantity)) { "Saldo físico comprometido pela recontagem" }

    @Transactional(propagation = MANDATORY)
    override fun cancelSale(plant: PlantId, product: UUID, quantity: Int) =
        FinishedDebit.cancelled(accounts.cancelSale(plant, product, quantity))

    @Transactional(propagation = MANDATORY)
    override fun inspectReturn(plant: PlantId, product: UUID, good: Int) =
        FinishedDebit.returned(accounts.inspectReturn(plant, product, good))

    /** O inventário inicial é registrado uma única vez; repetir a mesma requisição é aceito. */
    @Transactional(propagation = MANDATORY)
    override fun open(plant: PlantId, product: UUID, request: UUID, quantity: Int, actor: Actor): Boolean {
        accounts.lock(plant, product)
        val opened = accounts.open(plant, product, request, quantity, actor)
        ensureNoConflict(opened || accounts.openedWith(plant, product, request, quantity)) { "Inventário inicial já registrado" }
        return opened
    }

    @Transactional(propagation = MANDATORY)
    override fun correctOpening(plant: PlantId, product: UUID, quantity: Int): Long {
        accounts.lock(plant, product)
        // O bloqueio cria a linha do produto; sem inventário inicial, a gravação abaixo recusa.
        val current = balance(plant, product)
        val after = current.copy(opening = quantity.toLong())
        ensureNoConflict(after.physical - after.reserved - after.disputed >= 0) {
            "As vendas já comprometem mais kits do que a correção deixa"
        }
        ensureNoConflict(accounts.correctOpening(plant, product, quantity)) { "Registre o inventário inicial antes de corrigi-lo" }
        return current.opening
    }
}

@Service
class AssemblyStockService(private val separations: Separations) : AssemblyStock {
    override fun effects(plant: PlantId, parts: Set<UUID>?): Map<UUID, AssemblyEffect> = separations.effects(plant, parts)

    override fun forOrder(plant: PlantId, order: UUID): List<Separation> = separations.forOrders(plant, listOf(order))[order].orEmpty()

    override fun forOrders(plant: PlantId, orders: Collection<UUID>) = separations.forOrders(plant, orders)

    /** Cria as contas das peças em ordem estável; a escrita bloqueia cada linha até o fim da transação. */
    @Transactional(propagation = MANDATORY)
    override fun lockParts(plant: PlantId, parts: Collection<UUID>) = separations.touchParts(plant, parts.sorted())

    @Transactional(propagation = MANDATORY)
    override fun create(plant: PlantId, order: UUID, key: UUID, quantity: Int, parts: Map<UUID, Int>, actor: Actor): Separation {
        separations.insert(plant, order, key, quantity, parts, actor)
        return Separation(key, quantity, 0, false)
    }

    @Transactional(propagation = MANDATORY)
    override fun cancel(plant: PlantId, order: UUID, key: UUID, actor: Actor) = separations.cancel(plant, order, key, actor)

    @Transactional(propagation = MANDATORY)
    override fun close(plant: PlantId, order: UUID) = separations.cancelAll(plant, order)

    @Transactional(propagation = MANDATORY)
    override fun receive(plant: PlantId, order: UUID, receipt: UUID, quantity: Int, changeInReceipt: Int) {
        val current = forOrder(plant, order)
        if (current.isEmpty()) return
        val changes = allocateAssembly(current, separations.assigned(plant, order, receipt), quantity, changeInReceipt)
        changes.forEach { (separation, assigned) -> separations.assign(plant, order, separation, receipt, assigned) }
    }
}

@Service
class InternalStockService(private val accounts: MaterialAccounts, private val lots: InternalLots, private val clock: Clock) :
    InternalProductionStock {
    override fun receipts(plant: PlantId, order: UUID): List<InternalReceipt> = lots.receipts(plant, order)

    override fun available(plant: PlantId, material: UUID): BigDecimal = lots.available(plant, material)

    override fun consumptions(plant: PlantId, order: UUID): List<InternalUse> = lots.consumptions(plant, order)

    /** Unidades aceitas entram no extrato como movimento interno; as perdas ficam só na conferência. */
    @Transactional(propagation = MANDATORY)
    override fun receive(plant: PlantId, receiving: InternalReceiving, actor: Actor, actorName: String) {
        val now = LocalDateTime.now(clock)
        val movement = if (receiving.quantity > 0) {
            ensureNoConflict(accounts.open(plant, receiving.material).unitId == receiving.material.unitId) {
                "A unidade de estoque difere da unidade da ficha publicada"
            }
            UUID.randomUUID().also {
                accounts.append(
                    NewMovement(
                        plant,
                        receiving.material.id,
                        it,
                        MovementKind.INTERNAL,
                        receiving.quantity.toBigDecimal(),
                        actor,
                        occurredAt = now,
                    ),
                )
            }
        } else {
            null
        }
        lots.record(plant, receiving, movement, actor, actorName, now)
    }
}
