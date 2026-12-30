package erp.stock.application

import erp.shared.kernel.PlantId
import erp.stock.api.production.WaitingOrders
import erp.stock.domain.coverShortages
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation.MANDATORY
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Composição, 5.7: a cada entrada de saldo livre de um material (abertura, entrada, estorno, entrada interna ou reserva
 * devolvida), as OS liberadas com falta dele na fábrica reservam o que chegou, na mesma transação da entrada. As contas já
 * estão travadas por quem lança, e a trava serializa a cobertura com a liberação, a baixa e as outras entradas.
 */
@Service
class ShortageCoverage(
    private val accounts: MaterialAccounts,
    private val reservations: Reservations,
    private val waiting: WaitingOrders,
) {
    /** [skip] são as OS que devolvem a reserva (no encerramento ou ao receber peças do estoque): elas não voltam a reservar. */
    @Transactional(propagation = MANDATORY)
    fun cover(plant: PlantId, materials: Collection<UUID>, skip: Set<UUID> = emptySet()) {
        val queue = waiting.waiting(plant, materials).filter { it.orderId !in skip }
        if (queue.isEmpty()) return
        val locked = accounts.lockForReservation(plant, queue.map { it.materialId }.toSet())
        val reserved = reservations.totals(plant, queue.map { it.orderId }.toSet())
        for (cover in coverShortages(queue, locked, reserved)) {
            reservations.add(plant, cover.materialId, cover.orderId, cover.quantity)
        }
    }
}
