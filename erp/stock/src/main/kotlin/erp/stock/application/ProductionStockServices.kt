package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyEffect
import erp.stock.api.AssemblyStock
import erp.stock.api.AvailableMaterials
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
import erp.stock.domain.FinishedOpening
import erp.stock.domain.InternalLot
import erp.stock.domain.allocateAssembly
import erp.stock.domain.allocateLots
import erp.stock.domain.consumable
import erp.stock.domain.requireReservedConsumed
import erp.stock.domain.reservable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID

/** Reservas por OS. As contas são bloqueadas na mesma ordem estável dos lançamentos físicos. */
@Service
class ReservationService(
    private val accounts: MaterialAccounts,
    private val reservations: Reservations,
    private val lots: InternalLots,
    private val windows: MaterialWindows,
    private val coverage: ShortageCoverage,
) : StockReservations,
    AvailableMaterials {
    /** Leitura sem trava, para o aviso de falta: a reserva confere de novo, com as contas travadas. */
    override fun available(plant: PlantId, materialIds: Collection<UUID>): Map<UUID, Quantity> =
        windows.free(plant, materialIds).let { free -> materialIds.associateWith { Quantity.of(free[it] ?: BigDecimal.ZERO) } }

    /** O chamador bloqueou a OS e conferiu que ela ainda é rascunho. */
    @Transactional(propagation = MANDATORY)
    override fun reserve(plant: PlantId, orderId: UUID, lines: List<ReservationLine>, partial: Boolean): List<ReservationLine> {
        val locked = accounts.lockForReservation(plant, lines.map { it.materialId }.toSet())
        return reservable(lines, locked, partial).onEach { (material, _, quantity) ->
            reservations.insert(plant, material, orderId, quantity.value)
        }
    }

    /**
     * A baixa reduz físico e reservado na mesma quantidade e vincula o movimento ao apontamento. O que vem do livre entra antes
     * na reserva da OS, para a baixa ter o mesmo teto e a falta que resta da OS diminuir (composição, 7.2).
     */
    @Transactional(propagation = MANDATORY)
    override fun consume(
        plant: PlantId,
        orderId: UUID,
        reportId: UUID,
        lines: List<ReservationLine>,
        actor: Actor,
        occurredAt: LocalDateTime,
    ) {
        val materials = lines.map { it.materialId }.toSet()
        val locked = accounts.lockForReservation(plant, materials)
        val debits = consumable(lines, locked, reservations.left(plant, orderId, materials))
        val remaining = lots.remaining(plant, materials)
        for ((material, quantity, fromFree) in debits) {
            val movement = NewMovement(
                plant, material, UUID.randomUUID(), MovementKind.CONSUMPTION, quantity.negate(), actor,
                order = orderId, report = reportId, occurredAt = occurredAt,
            )
            take(movement, fromFree, remaining[material].orEmpty())
        }
    }

    /** Uma linha da baixa: o que vem do livre entra na reserva, a reserva baixa com teto e o movimento liga as entradas internas. */
    private fun take(movement: NewMovement, fromFree: BigDecimal, remaining: List<InternalLot>) {
        val (plant, material, request) = movement
        val order = checkNotNull(movement.order)
        if (fromFree.signum() > 0) reservations.add(plant, material, order, fromFree)
        requireReservedConsumed(reservations.consume(plant, material, order, movement.quantity.negate()))
        accounts.append(movement)
        for ((receipt, used) in allocateLots(remaining, Quantity.of(movement.quantity.negate()))) {
            lots.link(plant, receipt, request, used.value)
        }
    }

    /**
     * As contas travam numa leitura só, na mesma ordem da baixa do apontamento ([consume]): conta a conta, noutra ordem, o
     * encerramento e a baixa de vários materiais travariam um contra o outro.
     */
    @Transactional(propagation = MANDATORY)
    override fun releaseRemaining(plant: PlantId, order: UUID, materials: List<UUID>) {
        // A OS liberada com falta pode ter material sem conta na fábrica (composição, 5.5a): não há reserva a devolver.
        for (material in accounts.lockForReservation(plant, materials).keys) {
            reservations.relinquishRemaining(plant, material, order)
        }
        coverage.cover(plant, materials, skip = order)
    }

    override fun reserved(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>> =
        reservations.totals(plant, orders).mapValues { (_, materials) -> materials.mapValues { (_, total) -> Quantity.of(total) } }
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
    override fun hold(plant: PlantId, product: UUID, kits: Int) = accounts.hold(plant, product, kits)

    @Transactional(propagation = MANDATORY)
    override fun withdraw(plant: PlantId, product: UUID, kits: Int) = FinishedDebit.withdrawn(accounts.withdraw(plant, product, kits))

    @Transactional(propagation = MANDATORY)
    override fun settle(plant: PlantId, product: UUID, kits: Int) = FinishedDebit.settled(accounts.settle(plant, product, kits))

    @Transactional(propagation = MANDATORY)
    override fun reserveSale(plant: PlantId, product: UUID, quantity: Int) =
        FinishedDebit.reserved(accounts.reserveSale(plant, product, quantity))

    @Transactional(propagation = MANDATORY)
    override fun dispatchSale(plant: PlantId, product: UUID, quantity: Int) =
        FinishedDebit.dispatched(accounts.dispatchSale(plant, product, quantity))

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
        FinishedOpening.registered(opened) { accounts.openedWith(plant, product, request, quantity) }
        return opened
    }

    @Transactional(propagation = MANDATORY)
    override fun correctOpening(plant: PlantId, product: UUID, quantity: Int): Long {
        accounts.lock(plant, product)
        // O bloqueio cria a linha do produto; sem inventário inicial, a gravação abaixo recusa.
        val current = balance(plant, product)
        FinishedOpening.requireCorrectable(current, quantity)
        FinishedOpening.corrected(accounts.correctOpening(plant, product, quantity))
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
class InternalStockService(
    private val accounts: MaterialAccounts,
    private val lots: InternalLots,
    private val coverage: ShortageCoverage,
    private val clock: Clock,
) : InternalProductionStock {
    override fun receipts(plant: PlantId, order: UUID): List<InternalReceipt> = lots.receipts(plant, order)

    override fun available(plant: PlantId, material: UUID): Quantity = Quantity.of(lots.available(plant, material))

    override fun consumptions(plant: PlantId, order: UUID): List<InternalUse> = lots.consumptions(plant, order)

    /** Unidades aceitas entram no extrato como movimento interno; as perdas ficam só na conferência. */
    @Transactional(propagation = MANDATORY)
    override fun receive(plant: PlantId, receiving: InternalReceiving, actor: Actor, actorName: String) {
        val now = LocalDateTime.now(clock)
        val movement = if (receiving.quantity > 0) {
            accounts.open(plant, receiving.material).requireUnit(receiving.material.unitId)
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
        coverage.cover(plant, listOf(receiving.material.id))
    }
}
