package erp.stock.application

import erp.shared.kernel.Actor
import erp.stock.api.PartDemand
import erp.stock.api.PartMoved
import erp.stock.api.PartStockEntries
import erp.stock.api.StockPartsAllocated
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/** O ator de sistema que grava a reserva automática de uma entrada. */
val AUTO_RESERVATION_ACTOR = Actor("reserva-automatica", "sistema")

/**
 * A reserva automática da peça que entrou no estoque (Decisão 7 do plano do estoque de peças): depois do commit de quem a
 * pôs no estoque, numa transação própria, trava as OS liberadas que precisam dela ([PartDemand.lockNeeds]), reserva o
 * oferecível da peça·etapa a elas, da liberada há mais tempo à mais nova ([PartStockEntries.offer]), e entrega as peças a
 * cada OS ([PartDemand.receive]), que corta e reserva menos: OS → peças → materiais. Sem livre ou sem necessidade, não faz
 * nada, e nunca recusa a entrada, que já foi gravada.
 *
 * ponytail: a oferta que falha depois do commit da entrada, por uma queda do sistema ou por um impasse que o banco desfaz (só o
 * log o mostra), deixa a peça livre até a próxima entrada da mesma peça·etapa ou a próxima liberação; uma fila persistente de
 * ofertas resolve, se isso pesar.
 */
@Component
class PartAutoReservation(
    private val demand: PartDemand,
    private val entries: PartStockEntries,
    private val events: ApplicationEventPublisher,
) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun offer(event: PartMoved) {
        val needs = demand.lockNeeds(event.plant, event.partId, event.stage)
        val received = entries.offer(event.group, event.plant, needs, AUTO_RESERVATION_ACTOR)
        demand.receive(event.group, event.plant, received, AUTO_RESERVATION_ACTOR)
        received.keys.forEach { events.publishEvent(StockPartsAllocated(event.plant, it, event.partId)) }
    }
}
