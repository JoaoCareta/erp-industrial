package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.PartMoved
import erp.stock.api.StockPartsAllocated
import erp.stock.api.production.PartDemand
import erp.stock.api.production.PartStockEntries
import erp.stock.domain.PartEvent
import erp.stock.domain.PartStage
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.util.UUID

/** O ator de sistema que grava a reserva automática de uma entrada. */
val AUTO_RESERVATION_ACTOR = Actor("reserva-automatica", "sistema")

/** Uma transação da fábrica deixou as ofertas [entered] a fazer: um aviso por transação, com qualquer número de peças. */
data class PartsToOffer(val plant: PlantId, val entered: Set<PartOffer>)

/** Fecha a transação que aumentou o livre de peças: deixa a oferta de cada uma e publica [PartMoved] e, uma vez, [PartsToOffer]. */
@Component
class MovedParts(private val offers: PartOffers, private val events: ApplicationEventPublisher) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun announce(group: GroupId, plant: PlantId, moved: List<PartEvent>) =
        leave(group, plant, moved.associate { it.id to PartStage(it.partId, it.stage) })

    /** As prontas das [parts] que voltaram ao livre sem movimento, quando a separação solta o que tinha: cada oferta tem chave própria. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun freed(group: GroupId, plant: PlantId, parts: Collection<UUID>) =
        leave(group, plant, parts.associate { UUID.randomUUID() to PartStage(it, null) })

    private fun leave(group: GroupId, plant: PlantId, moved: Map<UUID, PartStage>) {
        if (moved.isEmpty()) return
        offers.add(group, plant, moved)
        val entered = moved.values.map { PartOffer(plant, group, it.partId, it.stage) }.toSet()
        entered.forEach { events.publishEvent(PartMoved(plant, group, it.partId, it.stage)) }
        events.publishEvent(PartsToOffer(plant, entered))
    }
}

/**
 * A reserva automática da peça que entrou no estoque: depois do commit de quem a pôs no estoque, faz todas as ofertas que
 * faltam na fábrica ([PartOffers]), as da entrada e as que uma falha ou uma queda deixou; ao subir, o sistema faz as de todas
 * as fábricas. Cada peça·etapa tem a própria transação ([PartOfferService]): a que falha vai ao log, continua pendente e não
 * segura as outras. Cada passada tenta cada uma uma vez só, primeiro as da entrada: a peça que acabou de chegar não espera
 * pelas que falham.
 */
@Component
class PartAutoReservation(private val offers: PartOffers, private val service: PartOfferService) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun offer(event: PartsToOffer) = make {
        val (now, before) = offers.pending(event.plant).entries.partition { it.key in event.entered }
        now + before
    }

    /** Nunca impede o arranque: a falha só vai ao log, e a próxima entrada tenta de novo. */
    override fun run(args: ApplicationArguments) = make { offers.pending().entries }

    private fun make(pending: () -> Iterable<Map.Entry<PartOffer, List<UUID>>>) = logged("Ofertas de peças pendentes não lidas") {
        pending().forEach { (offer, movements) -> logged("Oferta que continua pendente: $offer") { service.offer(offer, movements) } }
    }

    private inline fun logged(failure: String, action: () -> Unit) {
        runCatching(action).onFailure { log.error(failure, it) }
    }
}

/**
 * Uma oferta, em transação própria: trava as OS liberadas que precisam da peça ([PartDemand.lockNeeds]), reserva o oferecível
 * da peça·etapa a elas, da liberada há mais tempo à mais nova ([PartStockEntries.offer]), entrega as peças a cada OS
 * ([PartDemand.receive]), que corta e reserva menos, e apaga a pendência: OS → peças → materiais → pendência. O que reserva sai
 * do saldo lido depois da trava: de duas ofertas da mesma peça, a segunda não acha o que reservar. Sem livre ou sem
 * necessidade, só apaga a pendência.
 */
@Component
class PartOfferService(
    private val demand: PartDemand,
    private val entries: PartStockEntries,
    private val offers: PartOffers,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    fun offer(offer: PartOffer, movements: List<UUID>) = with(offer) {
        val received = entries.offer(group, plant, demand.lockNeeds(plant, partId, stage), AUTO_RESERVATION_ACTOR)
        demand.receive(group, plant, received, AUTO_RESERVATION_ACTOR)
        offers.remove(plant, movements)
        received.keys.forEach { events.publishEvent(StockPartsAllocated(plant, it, partId)) }
    }
}
