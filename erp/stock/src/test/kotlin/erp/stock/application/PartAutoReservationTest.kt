package erp.stock.application

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.production.PartDemand
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.boot.DefaultApplicationArguments
import java.lang.reflect.Proxy
import java.util.UUID

/** ADR 0044: cada oferta pendente é tentada uma vez por passada; a que falha fica e não segura as outras. */
@Tag("unit")
class PartAutoReservationTest {
    private val plant = PlantId("fabrica")
    private val group = GroupId("grupo")
    private val broken = UUID.randomUUID()
    private val roof = UUID.randomUUID()
    private val asked = mutableListOf<UUID>()
    private val queue = mutableListOf<Pair<PartOffer, UUID>>()

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    private val offers = object : PartOffers by unused() {
        override fun pending(plant: PlantId): Map<PartOffer, List<UUID>> = pending().filterKeys { it.plant == plant }

        override fun pending(): Map<PartOffer, List<UUID>> = queue.groupBy({ it.first }, { it.second })

        override fun remove(plant: PlantId, movements: List<UUID>) {
            queue.removeIf { (offer, movement) -> offer.plant == plant && movement in movements }
        }
    }

    /** Nenhuma OS espera peça; a pergunta pela [broken] falha sempre. */
    private val demand = object : PartDemand {
        override fun lockNeeds(plant: PlantId, part: UUID, stage: String?): List<StockNeed> {
            asked += part
            check(part != broken) { "Falha de ensaio" }
            return emptyList()
        }

        override fun receive(group: GroupId, plant: PlantId, parts: Map<UUID, List<StockPart>>, actor: Actor) = Unit
    }

    private val entries = object : PartStockEntries by unused() {
        override fun offer(group: GroupId, plant: PlantId, needs: List<StockNeed>, actor: Actor): Map<UUID, List<StockPart>> = emptyMap()
    }

    private fun reservation(offers: PartOffers = this.offers) =
        PartAutoReservation(offers, PartOfferService(demand, entries, offers) { error("nada a publicar") })

    private fun entered(part: UUID, at: PlantId = plant) {
        queue += PartOffer(at, group, part, "Corte") to UUID.randomUUID()
    }

    private fun entry(part: UUID) = PartsToOffer(plant, setOf(PartOffer(plant, group, part, "Corte")))

    @Test fun anOfferThatAlwaysFailsStaysAndNeverHoldsTheOthers() {
        repeat(2) { entered(broken) }
        entered(roof)
        reservation().offer(entry(broken))
        assertEquals(listOf(broken, roof), asked)
        assertEquals(listOf(broken, broken), queue.map { it.first.partId })
        reservation().offer(entry(broken))
        assertEquals(listOf(broken, roof, broken), asked)
    }

    /** A peça que acabou de chegar passa à frente das que já estavam na fila, qualquer que seja a ordem da chave. */
    @Test fun whatJustEnteredIsOfferedFirst() {
        val wall = UUID.randomUUID()
        listOf(wall, broken, roof).forEach { entered(it) }
        reservation().offer(entry(roof))
        assertEquals(listOf(roof, wall, broken), asked)
    }

    @Test fun anEntryOffersItsPlantAndTheStartOffersEveryPlant() {
        entered(roof)
        entered(roof, PlantId("outra"))
        reservation().offer(entry(roof))
        assertEquals(listOf(PlantId("outra")), queue.map { it.first.plant })
        reservation().run(DefaultApplicationArguments())
        assertEquals(emptyList<Pair<PartOffer, UUID>>(), queue)
    }

    /** A devolução repetida não grava movimento: nenhuma oferta fica pendente e ninguém é avisado. */
    @Test fun aRepeatThatMovedNothingLeavesNoOffer() = MovedParts(unused()) { error("nada a publicar") }.announce(group, plant, emptyList())

    @Test fun aQueueThatCannotBeReadNeverStopsTheStart() = reservation(unused()).run(DefaultApplicationArguments())
}
