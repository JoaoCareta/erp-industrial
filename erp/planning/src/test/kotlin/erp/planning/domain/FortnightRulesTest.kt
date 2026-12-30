package erp.planning.domain

import erp.planning.api.DaySale
import erp.planning.api.Direction
import erp.shared.kernel.Quantity
import erp.stock.api.planning.ItemUse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Tendência da quinzena: a reta dos 15 dias até hoje e o dia da fábrica de cada saída. */
@Tag("unit")
class FortnightRulesTest {
    private val item = UUID(0, 1)
    private val saoPaulo = ZoneId.of("America/Sao_Paulo")

    private fun series(vararg days: Int) = days.map { Quantity.of(it.toBigDecimal()) }

    private fun q(text: String) = Quantity.of(BigDecimal(text))

    @Test fun trendFollowsTheLeastSquaresPaceOfToday() {
        val trend = trend(series(4, 4, 5, 4, 5, 6, 5, 6, 6, 5, 7, 6, 7, 7, 7))
        assertEquals(q("84"), trend.total)
        assertEquals(q("107.25"), trend.forecast)
        assertEquals(q("0.221429"), trend.slope)
        assertEquals(q("0.276786"), trend.change)
        assertEquals(Direction.UP, trend.direction)
    }

    @Test fun paceNeverGoesBelowZero() {
        val trend = trend(series(9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 0, 0, 0, 0, 0))
        assertEquals(q("45"), trend.total)
        assertEquals(Quantity.ZERO, trend.forecast)
        assertEquals(q("-1"), trend.change)
        assertEquals(Direction.DOWN, trend.direction)
    }

    @Test fun aSeriesOfOtherLengthIsRefused() {
        assertThrows<IllegalArgumentException> { trend(series(1, 2, 3)) }
    }

    @Test fun flatSeriesKeepsThePace() {
        val trend = trend(series(5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5))
        assertEquals(q("75"), trend.forecast)
        assertEquals(Quantity.ZERO, trend.slope)
        assertEquals(Quantity.ZERO, trend.change)
        assertEquals(Direction.STEADY, trend.direction)
    }

    @Test fun emptySeriesIsSteady() {
        val trend = trend(List(FORTNIGHT_DAYS) { Quantity.ZERO })
        assertEquals(Quantity.ZERO, trend.total)
        assertEquals(Quantity.ZERO, trend.forecast)
        assertEquals(Quantity.ZERO, trend.change)
        assertEquals(Direction.STEADY, trend.direction)
    }

    @Test fun steadyInsideTheBand() {
        assertEquals(Direction.STEADY, direction(BigDecimal("0.049")))
        assertEquals(Direction.STEADY, direction(BigDecimal("-0.049")))
        assertEquals(Direction.UP, direction(BigDecimal("0.05")))
        assertEquals(Direction.DOWN, direction(BigDecimal("-0.05")))
    }

    @Test fun windowCountsFifteenDaysUntilToday() {
        val window = Window(LocalDate.of(2026, 12, 21))
        assertEquals(LocalDate.of(2026, 12, 7), window.first)
        assertEquals(LocalDate.of(2027, 1, 5), window.next)
        assertEquals(0, window.day(LocalDate.of(2026, 12, 7)))
        assertEquals(14, window.day(LocalDate.of(2026, 12, 21)))
        assertNull(window.day(LocalDate.of(2026, 12, 6)))
        assertNull(window.day(LocalDate.of(2026, 12, 22)))
        assertEquals(Instant.parse("2026-12-07T03:00:00Z"), window.start(saoPaulo))
    }

    @Test fun useLandsOnThePlantDay() {
        val window = Window(LocalDate.of(2026, 12, 21))
        val uses = listOf(
            ItemUse(item, Instant.parse("2026-12-22T02:30:00Z"), q("2")),
            ItemUse(item, Instant.parse("2026-12-21T12:00:00Z"), q("1.5")),
            ItemUse(item, Instant.parse("2026-12-07T02:59:00Z"), q("9")),
            ItemUse(item, Instant.parse("2026-12-07T03:00:00Z"), q("4")),
        )
        val daily = dailyByInstant(uses, saoPaulo, window).getValue(item)
        assertEquals(FORTNIGHT_DAYS, daily.size)
        assertEquals(q("3.5"), daily[14])
        assertEquals(q("4"), daily[0])
        assertEquals(q("7.5"), daily.fold(Quantity.ZERO, Quantity::plus))
    }

    @Test fun useLandsOnThePlantDayAcrossDaylightSaving() {
        val newYork = ZoneId.of("America/New_York")
        val window = Window(LocalDate.of(2026, 11, 8))
        val uses = listOf(
            ItemUse(item, Instant.parse("2026-11-01T04:30:00Z"), q("1")),
            ItemUse(item, Instant.parse("2026-11-02T04:30:00Z"), q("2")),
        )
        val daily = dailyByInstant(uses, newYork, window).getValue(item)
        assertEquals(q("3"), daily[7])
        assertEquals(Quantity.ZERO, daily[8])
        assertEquals(Instant.parse("2026-11-09T05:00:00Z"), window.expiresAt(newYork))
    }

    @Test fun salesLandOnTheirCommercialDate() {
        val window = Window(LocalDate.of(2026, 12, 21))
        val sales = listOf(
            DaySale(item, LocalDate.of(2026, 12, 21), 3),
            DaySale(item, LocalDate.of(2026, 12, 21), 2),
            DaySale(item, LocalDate.of(2026, 12, 8), 1),
            DaySale(item, LocalDate.of(2026, 12, 6), 7),
        )
        val daily = dailyByDate(sales, window).getValue(item)
        assertEquals(q("5"), daily[14])
        assertEquals(q("1"), daily[1])
        assertEquals(q("6"), daily.fold(Quantity.ZERO, Quantity::plus))
    }

    @Test fun expiresAtTheNextPlantMidnight() {
        assertEquals(Instant.parse("2026-12-22T03:00:00Z"), Window(LocalDate.of(2026, 12, 21)).expiresAt(saoPaulo))
    }
}
