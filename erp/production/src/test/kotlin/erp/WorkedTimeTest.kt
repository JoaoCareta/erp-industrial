package erp

import erp.access.api.WorkWindow
import erp.production.domain.WORKED_MINUTES_MAX
import erp.production.domain.Worked
import erp.production.domain.WorkedTime
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A regra do tempo trabalhado: o relógio cortado pelos trechos do setor, o tempo informado e a correção. */
@Tag("unit")
class WorkedTimeTest {
    private val monday = LocalDate.of(2026, 12, 14)
    private val tuesday = monday.plusDays(1)
    private val utc: ZoneId = ZoneOffset.UTC
    private val saoPaulo: ZoneId = ZoneId.of("America/Sao_Paulo")

    private fun window(start: Int, end: Int, minutes: Int = 0) = WorkWindow(LocalTime.of(start, 0), LocalTime.of(end, minutes))

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute)

    private fun rejects(message: String, block: () -> Unit) = assertEquals(message, assertThrows<DomainError.Invalid>(block).message)

    @Test
    fun theNightAndTheLunchAreOutOfTheClock() {
        val day = listOf(WorkWindow(LocalTime.of(7, 0), LocalTime.of(11, 30)), WorkWindow(LocalTime.of(13, 0), LocalTime.of(17, 0)))
        val windows = mapOf(monday to day, tuesday to day)

        assertEquals(185L, WorkedTime.clipped(at(monday, 16, 10), at(tuesday, 9, 15), windows))
    }

    @Test
    fun overlappingTeamsCountOnce() {
        val windows = mapOf(monday to listOf(window(6, 14), window(8, 17)))

        assertEquals(480L, WorkedTime.clipped(at(monday, 7), at(monday, 15), windows))
    }

    @Test
    fun theOrderOfTheWindowsDoesNotMatter() {
        val windows = mapOf(monday to listOf(window(13, 17), window(7, 11)))

        assertEquals(480L, WorkedTime.clipped(at(monday, 7), at(monday, 17), windows))
    }

    @Test
    fun aDayOffCountsNothing() {
        val windows = mapOf(monday to listOf(window(7, 17)))

        assertEquals(0L, WorkedTime.clipped(at(tuesday, 8), at(tuesday, 12), windows))
        assertEquals(60L, WorkedTime.clipped(at(monday, 16), at(tuesday, 12), windows))
    }

    @Test
    fun aWeekendInASectorWithScheduleCountsNothing() {
        val saturday = LocalDate.of(2026, 12, 19)
        val windows = mapOf(saturday to emptyList<WorkWindow>(), saturday.plusDays(1) to emptyList())

        assertEquals(0L, WorkedTime.clipped(at(saturday, 10), at(saturday.plusDays(1), 15), windows))
    }

    @Test
    fun aSectorWithoutScheduleCountsTheWholeClock() {
        assertEquals(270L, WorkedTime.clipped(at(monday, 22), at(tuesday, 2, 30), emptyMap()))
    }

    @Test
    fun aStartAndAReportInsideTheLunchAreZero() {
        val windows = mapOf(monday to listOf(window(7, 11, 30), window(13, 17)))

        assertEquals(0L, WorkedTime.clipped(at(monday, 12), at(monday, 12, 40), windows))
    }

    @Test
    fun theFactoryDayIsUsedNotTheUtcDay() {
        // 23h30 em São Paulo de segunda é 02h30 UTC de terça: o dia do trecho é o da fábrica.
        val windows = mapOf(monday to listOf(window(7, 23, 45)), tuesday to listOf(window(7, 17)))
        val started = LocalDateTime.of(2026, 12, 15, 2, 30)

        val worked = WorkedTime.of(started, null, started.plusMinutes(10), saoPaulo, windows)

        assertEquals(Worked(started, 10L, false), worked)
    }

    @Test
    fun withoutAStartTheTypedTimeIsRequired() {
        rejects("Informe quanto tempo levou") { WorkedTime.of(null, null, at(monday, 10), utc, emptyMap()) }
    }

    @Test
    fun theTypedTimeGoesFromOneMinuteTo99h59() {
        rejects("Informe um tempo de 1 min a 99 h 59") { WorkedTime.of(null, 0, at(monday, 10), utc, emptyMap()) }
        rejects("Informe um tempo de 1 min a 99 h 59") { WorkedTime.of(null, WORKED_MINUTES_MAX + 1, at(monday, 10), utc, emptyMap()) }
        assertEquals(Worked(null, 1L, true), WorkedTime.of(null, 1, at(monday, 10), utc, emptyMap()))
        assertEquals(Worked(null, 5999L, true), WorkedTime.of(null, WORKED_MINUTES_MAX, at(monday, 10), utc, emptyMap()))
    }

    @Test
    fun withAStartTheTypedTimeIsIgnored() {
        val started = at(monday, 8)

        assertEquals(Worked(started, 90L, false), WorkedTime.of(started, 5000, at(monday, 9, 30), utc, emptyMap()))
        assertEquals(Worked(started, 90L, false), WorkedTime.of(started, 0, at(monday, 9, 30), utc, emptyMap()))
    }

    @Test
    fun theCorrectionHasTheSameLimits() {
        rejects("Informe um tempo de 1 min a 99 h 59") { WorkedTime.corrected(0) }
        rejects("Informe um tempo de 1 min a 99 h 59") { WorkedTime.corrected(WORKED_MINUTES_MAX + 1) }
        assertEquals(1L, WorkedTime.corrected(1))
        assertEquals(5999L, WorkedTime.corrected(WORKED_MINUTES_MAX))
    }
}
