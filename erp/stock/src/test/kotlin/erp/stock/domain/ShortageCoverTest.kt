package erp.stock.domain

import erp.shared.kernel.Quantity
import erp.stock.api.production.WaitingReservation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

/** Composição, 5.7: a entrada de saldo livre cobre a falta das OS liberadas com falta, a mais antiga primeiro, com teto. */
@Tag("unit")
class ShortageCoverTest {
    private val unit = UUID.randomUUID()
    private val plate = UUID.randomUUID()
    private val box = UUID.randomUUID()
    private val oldest = UUID.randomUUID()
    private val newest = UUID.randomUUID()

    private fun waiting(order: UUID, material: UUID, required: String, unitId: UUID = unit) =
        WaitingReservation(order, material, unitId, Quantity.of(BigDecimal(required)))

    private fun free(vararg balances: Pair<UUID, String>) = balances.associate { (material, free) ->
        material to
            ReservableAccount(unit, BigDecimal(free))
    }

    private fun List<ShortageCover>.shown() = map { Triple(it.materialId, it.orderId, it.quantity.toPlainString()) }

    @Test fun theOldestOrderIsCoveredFirstAndTheNewestTakesWhatIsLeft() {
        val queue = listOf(waiting(oldest, plate, "10"), waiting(newest, plate, "10"))
        val reserved = mapOf(oldest to mapOf(plate to BigDecimal("6")))
        assertEquals(
            listOf(Triple(plate, oldest, "4"), Triple(plate, newest, "3")),
            coverShortages(queue, free(plate to "7"), reserved).shown(),
        )
    }

    @Test fun theCoverNeverGoesBeyondTheShortageNorTheFreeBalance() {
        val queue = listOf(waiting(oldest, plate, "10"), waiting(oldest, box, "2"))
        assertEquals(
            listOf(Triple(plate, oldest, "10"), Triple(box, oldest, "0.5")),
            coverShortages(queue, free(plate to "25", box to "0.5"), emptyMap()).shown(),
        )
        val covered = mapOf(oldest to mapOf(plate to BigDecimal("10")))
        assertEquals(emptyList<ShortageCover>(), coverShortages(listOf(waiting(oldest, plate, "10")), free(plate to "5"), covered))
    }

    @Test fun nothingIsCoveredWithoutFreeBalanceAccountOrTheSameUnit() {
        val queue = listOf(waiting(oldest, plate, "10"), waiting(newest, box, "1"), waiting(newest, plate, "1", unitId = UUID.randomUUID()))
        assertEquals(emptyList<ShortageCover>(), coverShortages(queue, free(plate to "0"), emptyMap()))
        assertEquals(emptyList<ShortageCover>(), coverShortages(queue.take(1), free(plate to "-2"), emptyMap()))
        assertEquals(listOf(Triple(plate, oldest, "3")), coverShortages(queue, free(plate to "3"), emptyMap()).shown())
    }
}
