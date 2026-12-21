package erp.stock.application

import erp.engineering.api.StockCatalog
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.AssemblyEffect
import erp.stock.api.AssemblyStock
import erp.stock.api.AvailableMaterials
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import erp.stock.api.MaterialPosted
import erp.stock.api.MovementKind
import erp.stock.api.NegativeStock
import erp.stock.api.OrderDebit
import erp.stock.api.ReservationLine
import erp.stock.api.Separation
import erp.stock.api.StockAlert
import erp.stock.api.StockReservations
import erp.stock.api.StockWentNegative
import erp.stock.domain.Bundles
import erp.stock.domain.ConsumptionDraw
import erp.stock.domain.FinishedDebit
import erp.stock.domain.FinishedOpening
import erp.stock.domain.InternalLot
import erp.stock.domain.PartSaving
import erp.stock.domain.ReportDebit
import erp.stock.domain.ReservableAccount
import erp.stock.domain.afterUse
import erp.stock.domain.allocateAssembly
import erp.stock.domain.allocateLots
import erp.stock.domain.consumableInTurn
import erp.stock.domain.partSavings
import erp.stock.domain.reservable
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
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
    private val catalog: StockCatalog,
    private val events: ApplicationEventPublisher,
) : StockReservations,
    AvailableMaterials,
    NegativeStock {
    /** Leitura sem trava, para o aviso de falta: a reserva confere de novo, com as contas travadas. */
    override fun available(plant: PlantId, materialIds: Collection<UUID>): Map<UUID, Quantity> =
        windows.free(plant, materialIds).let { free -> materialIds.associateWith { Quantity.of(free[it] ?: BigDecimal.ZERO) } }

    /** O chamador bloqueou a OS e conferiu que ela ainda é rascunho. O que as peças poupam entra depois do reservado. */
    @Transactional(propagation = MANDATORY)
    override fun reserve(
        plant: PlantId,
        orderId: UUID,
        lines: List<ReservationLine>,
        partial: Boolean,
        spared: List<ReservationLine>,
    ): List<ReservationLine> {
        val locked = accounts.lockForReservation(plant, (lines + spared).map { it.materialId }.toSet())
        val reserved = reservable(lines, locked, partial).onEach { (material, _, quantity) ->
            reservations.insert(plant, material, orderId, quantity.value)
        }
        for ((material, _, quantity) in spared.filter { it.materialId in locked }) {
            reservations.spare(plant, material, orderId, quantity.value)
        }
        return reserved
    }

    /**
     * A baixa reduz o físico pela quantidade inteira e vincula o movimento ao apontamento. O que vem do livre entra antes na
     * reserva da OS, para a falta que resta da OS diminuir (composição, 7.2); o que passa da reserva e do livre deixa o estoque
     * negativo e publica [StockWentNegative] depois de gravar (Economia). A baixa guarda a sua origem para a devolução.
     */
    @Transactional(propagation = MANDATORY)
    override fun consume(
        group: GroupId,
        plant: PlantId,
        orderId: UUID,
        reportId: UUID,
        lines: List<ReservationLine>,
        actor: Actor,
        occurredAt: LocalDateTime,
    ) = consume(group, plant, listOf(OrderDebit(orderId, reportId, lines)), actor, occurredAt)

    /** As contas travam e a reserva e as entradas internas são lidas uma vez para todas as OS; cada OS baixa na sua vez. */
    @Transactional(propagation = MANDATORY)
    override fun consume(group: GroupId, plant: PlantId, debits: List<OrderDebit>, actor: Actor, occurredAt: LocalDateTime) {
        val materials = debits.flatMap { debit -> debit.lines.map { it.materialId } }.toSet()
        val locked = lockOpening(group, plant, materials)
        val left = reservations.left(plant, debits.map { it.orderId }, materials)
        val drawn = consumableInTurn(debits, locked, left).flatMap { (debit, lines) -> lines.map { debit to it } }
        val remaining = lots.remaining(plant, materials).toMutableMap()
        for ((debit, line) in drawn) take(Draw(plant, debit, line, actor, occurredAt), remaining)
        for ((debit, line) in drawn.filter { it.second.draw.beyondFree.signum() > 0 }) {
            events.publishEvent(StockWentNegative(plant, line.materialId, debit.orderId, Quantity.of(line.draw.beyondFree)))
        }
    }

    /**
     * O material ativo sem conta na fábrica abre a conta como na primeira entrada (o cadastro fica travado até o commit) e a
     * leitura travada se repete com ele; o que não está no cadastro ativo continua sem conta.
     */
    private fun lockOpening(group: GroupId, plant: PlantId, materials: Set<UUID>): Map<UUID, ReservableAccount> {
        val locked = accounts.lockForReservation(plant, materials)
        val missing = (materials - locked.keys).sorted().mapNotNull { catalog.lockForReceipt(group, it) }
        if (missing.isEmpty()) return locked
        missing.forEach { accounts.open(plant, it) }
        return accounts.lockForReservation(plant, materials)
    }

    /** Uma linha da baixa de uma OS, com o momento e quem baixa. */
    private class Draw(val plant: PlantId, val debit: OrderDebit, val line: ReportDebit, val actor: Actor, val occurredAt: LocalDateTime)

    /**
     * Uma linha da baixa: o livre entra na reserva, a reserva baixa com teto e o movimento liga as entradas internas que há, que
     * encolhem para a linha seguinte ([remaining]).
     */
    private fun take(draw: Draw, remaining: MutableMap<UUID, List<InternalLot>>) {
        val (material, quantity, split) = draw.line
        val movement = NewMovement(
            draw.plant, material, UUID.randomUUID(), MovementKind.CONSUMPTION, quantity.negate(), draw.actor,
            order = draw.debit.orderId, report = draw.debit.reportId, occurredAt = draw.occurredAt, draw = split,
        )
        drawReservation(draw.plant, material, draw.debit.orderId, split)
        accounts.append(movement)
        val uses = allocateLots(remaining[material].orEmpty(), Quantity.of(quantity))
        for ((receipt, used) in uses) lots.link(draw.plant, receipt, movement.request, used.value)
        remaining[material] = afterUse(remaining[material].orEmpty(), uses)
    }

    private fun drawReservation(plant: PlantId, material: UUID, order: UUID, draw: ConsumptionDraw) {
        if (draw.fromFree.signum() > 0) reservations.add(plant, material, order, draw.fromFree)
        if (draw.reserved.signum() > 0) {
            check(reservations.consume(plant, material, order, draw.reserved)) { "A reserva travada da OS cobre a baixa" }
        }
    }

    /**
     * Cada baixa do apontamento sem devolução ganha um movimento de devolução; a reserva da OS recupera só o que aquela baixa
     * tirou dela e perde o livre que entrou nela, e o que voltar ao livre cobre a falta das OS liberadas com falta (composição,
     * 5.7). O chamador travou a OS.
     */
    @Transactional(propagation = MANDATORY)
    override fun restore(plant: PlantId, orderId: UUID, reportId: UUID, actor: Actor, occurredAt: LocalDateTime) {
        val consumptions = reservations.unreturned(plant, orderId, reportId)
        val materials = consumptions.map { it.material }.toSet()
        accounts.lockForReservation(plant, materials)
        for ((movement, material, quantity, draw) in consumptions.sortedBy { it.material }) {
            accounts.append(
                NewMovement(
                    plant, material, UUID.randomUUID(), MovementKind.RETURN, quantity, actor,
                    source = movement, order = orderId, report = reportId, occurredAt = occurredAt,
                ),
            )
            undoReservation(plant, material, orderId, draw)
        }
        coverage.cover(plant, materials)
        materials.sorted().forEach { events.publishEvent(MaterialPosted(plant, it)) }
    }

    private fun undoReservation(plant: PlantId, material: UUID, order: UUID, draw: ConsumptionDraw) {
        if (draw.reserved.signum() > 0) {
            check(reservations.releaseDraw(plant, material, order, draw)) { "A reserva travada da OS comporta a devolução" }
        }
    }

    override fun alerts(plant: PlantId): List<StockAlert> = windows.negative(plant)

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
        coverage.cover(plant, materials, skip = setOf(order))
    }

    /**
     * As contas travam numa leitura só, como na baixa; o que resta da reserva é lido com elas travadas e a devolução tem teto
     * ([partSavings]). O que volta ao livre cobre a falta das outras OS, nunca a da própria.
     */
    @Transactional(propagation = MANDATORY)
    override fun reduce(plant: PlantId, lines: Map<UUID, List<ReservationLine>>) {
        val materials = lines.values.flatten().map { it.materialId }.toSet()
        if (materials.isEmpty()) return
        val locked = accounts.lockForReservation(plant, materials).keys
        for (saving in partSavings(lines, reservations.left(plant, lines.keys, materials), locked)) save(plant, saving)
        coverage.cover(plant, materials, skip = lines.keys)
    }

    /** O que sai do resto da reserva volta ao livre; o que passa dele entra reservado e devolvido, como na liberação. */
    private fun save(plant: PlantId, saving: PartSaving) {
        val (order, material, returned, spared) = saving
        if (returned.signum() > 0) {
            check(reservations.relinquish(plant, material, order, returned)) { "A reserva travada da OS cobre a devolução" }
        }
        if (spared.signum() > 0) reservations.spare(plant, material, order, spared)
    }

    override fun reserved(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>> =
        reservations.totals(plant, orders).mapValues { (_, materials) -> materials.mapValues { (_, total) -> Quantity.of(total) } }

    override fun left(plant: PlantId, orders: Collection<UUID>): Map<UUID, Map<UUID, Quantity>> =
        reservations.left(plant, orders).mapValues { (_, materials) -> materials.mapValues { (_, left) -> Quantity.of(left) } }
}

@Service
class FinishedStockService(private val accounts: FinishedAccounts) : FinishedStock {
    override fun balance(plant: PlantId, product: UUID): KitBalance = balances(plant, listOf(product)).getValue(product)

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

    @Transactional(propagation = MANDATORY)
    override fun reverseInspection(plant: PlantId, product: UUID, good: Int) =
        FinishedDebit.inspectionReversed(accounts.reverseInspection(plant, product, good))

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
class AssemblyStockService(private val separations: Separations, private val accounts: FinishedAccounts) : AssemblyStock {
    override fun effects(plant: PlantId, parts: Set<UUID>?): Map<UUID, AssemblyEffect> = separations.effects(plant, parts)

    override fun forOrder(plant: PlantId, order: UUID): List<Separation> = separations.forOrders(plant, listOf(order))[order].orEmpty()

    override fun forOrders(plant: PlantId, orders: Collection<UUID>) = separations.forOrders(plant, orders)

    /** Cria as contas das peças em ordem estável; a escrita bloqueia cada linha até o fim da transação. */
    @Transactional(propagation = MANDATORY)
    override fun lockParts(plant: PlantId, parts: Collection<UUID>) = separations.touchParts(plant, parts.sorted())

    @Transactional(propagation = MANDATORY)
    override fun create(
        plant: PlantId,
        order: UUID,
        separation: Separation,
        parts: Map<UUID, Int>,
        actor: Actor,
        products: Map<UUID, Int>,
    ): Separation {
        synced(plant, order, products.isNotEmpty()) {
            separations.insert(plant, order, separation, parts, actor)
            separations.insertBundle(plant, order, separation.id, products)
        }
        return separation
    }

    @Transactional(propagation = MANDATORY)
    override fun cancel(plant: PlantId, order: UUID, key: UUID, actor: Actor) = synced(plant, order) {
        separations.cancel(plant, order, key, actor)
    }

    @Transactional(propagation = MANDATORY)
    override fun close(plant: PlantId, order: UUID) = synced(plant, order) { separations.cancelAll(plant, order) }

    @Transactional(propagation = MANDATORY)
    override fun lose(plant: PlantId, order: UUID, lost: Map<UUID, Int>) = synced(plant, order) { separations.lose(plant, order, lost) }

    @Transactional(propagation = MANDATORY)
    override fun receive(plant: PlantId, order: UUID, receipt: UUID, quantity: Int, changeInReceipt: Int) {
        val current = forOrder(plant, order)
        if (current.isEmpty()) return
        val changes = allocateAssembly(current, separations.assigned(plant, order, receipt), quantity, changeInReceipt)
        synced(plant, order) {
            changes.forEach { (separation, assigned) -> separations.assign(plant, order, separation, receipt, assigned) }
        }
    }

    /**
     * Aplica [change] às separações da OS e leva ao saldo de acabados o que os produtos do kit ganharam ou perderam (ADR 0028),
     * produto a produto em ordem estável, soltando antes de tomar. A OS sem produto de kit custa uma leitura e não grava nada,
     * a não ser que a mudança grave os primeiros ([bundled]).
     */
    private fun synced(plant: PlantId, order: UUID, bundled: Boolean = false, change: () -> Unit) {
        val before = bundles(plant, order) ?: if (bundled) emptyMap() else return change()
        change()
        for (shift in Bundles.shifts(before, bundles(plant, order).orEmpty())) {
            if (shift.released > 0) FinishedDebit.bundled(accounts.releaseBundle(plant, shift.product, shift.released))
            if (shift.restored > 0) FinishedDebit.bundled(accounts.restoreBundle(plant, shift.product, shift.restored))
            if (shift.separated > 0) FinishedDebit.bundled(accounts.separateBundle(plant, shift.product, shift.separated))
            if (shift.used > 0) FinishedDebit.bundled(accounts.useBundle(plant, shift.product, shift.used))
        }
    }

    /** O que os produtos do kit têm separado e usado nas separações da OS; nulo na OS sem produto de kit. */
    private fun bundles(plant: PlantId, order: UUID): Map<UUID, AssemblyEffect>? =
        separations.bundleComponents(plant, order).takeIf { it.isNotEmpty() }?.let { Bundles.effects(forOrder(plant, order), it) }
}
