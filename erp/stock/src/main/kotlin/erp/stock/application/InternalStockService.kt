package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.InternalProductionStock
import erp.stock.api.InternalReceipt
import erp.stock.api.InternalReceiving
import erp.stock.api.InternalUse
import erp.stock.domain.MovementKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID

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

    override fun settled(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long> = lots.settled(plant, orders)

    /**
     * Unidades aceitas entram no extrato como movimento interno; as perdas ficam só na conferência. A conta trava nos dois casos:
     * a fila das OS com falta ([ShortageCoverage]) só vale lida sob essa trava.
     */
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
            accounts.lock(plant, receiving.material.id)
            null
        }
        lots.record(plant, receiving, movement, actor, actorName, now)
        coverage.cover(plant, listOf(receiving.material.id))
    }
}
