package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.Separation
import erp.stock.domain.AssemblyEffect
import erp.stock.domain.BundleShift
import erp.stock.domain.Bundles
import erp.stock.domain.FinishedDebit
import erp.stock.domain.allocateAssembly
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class AssemblyStockService(
    private val separations: Separations,
    private val accounts: BundleAccounts,
    private val movedParts: MovedParts,
) : AssemblyStock {
    override fun used(plant: PlantId, order: UUID): Map<UUID, Long> = separations.used(plant, order)

    override fun forOrder(plant: PlantId, order: UUID): List<Separation> = separations.forOrders(plant, listOf(order))[order].orEmpty()

    override fun forOrders(plant: PlantId, orders: Collection<UUID>) = separations.forOrders(plant, orders)

    /** Cria as contas das peças em ordem estável; a escrita bloqueia cada linha até o fim da transação. */
    @Transactional(propagation = MANDATORY)
    override fun lockParts(plant: PlantId, parts: Collection<UUID>) = separations.touchParts(plant, parts.sorted())

    @Transactional(propagation = MANDATORY)
    override fun create(plant: PlantId, order: UUID, separation: Separation, parts: Map<UUID, Int>, actor: Actor): Separation {
        separations.insert(plant, order, separation, parts, actor)
        return separation
    }

    @Transactional(propagation = MANDATORY)
    override fun createBundle(plant: PlantId, order: UUID, separation: Separation, products: Map<UUID, Int>, actor: Actor): Separation {
        synced(plant, order, bundled = true) {
            separations.insert(plant, order, separation, emptyMap(), actor)
            separations.insertBundle(plant, order, separation.id, products)
        }
        return separation
    }

    @Transactional(propagation = MANDATORY)
    override fun cancel(group: GroupId, plant: PlantId, order: UUID, key: UUID, actor: Actor) {
        val parts = separations.parts(plant, order, key)
        lockParts(plant, parts)
        synced(plant, order) { separations.cancel(plant, order, key, actor) }
        movedParts.announce(group, plant, emptyList(), parts)
    }

    /**
     * Cancela as separações em aberto da OS que encerra, com as peças dela já travadas, e devolve as que elas soltaram, para quem
     * chama oferecer; dali em diante, o que todas usaram conta só pelo total dela ([used]).
     */
    @Transactional(propagation = MANDATORY)
    fun close(plant: PlantId, order: UUID): List<UUID> {
        val parts = separations.openParts(plant, order)
        synced(plant, order) { separations.settleAll(plant, order) }
        return parts
    }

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
        val before = bundles(plant, order, bundled) ?: return change()
        change()
        Bundles.shifts(before, bundles(plant, order, bundled = true).orEmpty()).forEach { move(plant, it) }
    }

    /** Cada parcela da [shift] que não é zero, na ordem que solta antes de tomar; a que passa do teto recusa a operação. */
    private fun move(plant: PlantId, shift: BundleShift) = listOf(
        shift.released to accounts::release,
        shift.restored to accounts::restore,
        shift.separated to accounts::separate,
        shift.used to accounts::use,
    ).filter { (kits, _) -> kits > 0 }.forEach { (kits, write) -> FinishedDebit.bundled(write(plant, shift.product, kits)) }

    /**
     * O que os produtos do kit têm separado e usado nas separações da OS; na OS sem produto de kit, nada, ou nulo se ela não
     * é de kit ([bundled] falso).
     */
    private fun bundles(plant: PlantId, order: UUID, bundled: Boolean): Map<UUID, AssemblyEffect>? {
        val components = separations.bundleComponents(plant, order)
        if (components.isEmpty()) return emptyMap<UUID, AssemblyEffect>().takeIf { bundled }
        return Bundles.effects(forOrder(plant, order), components)
    }
}
