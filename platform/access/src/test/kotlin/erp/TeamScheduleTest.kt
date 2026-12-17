package erp

import erp.access.api.WorkWindow
import erp.access.domain.AdminTeam
import erp.access.domain.SectorSchedule
import erp.access.domain.Shift
import erp.access.domain.TeamInput
import erp.access.domain.TeamSchedule
import erp.access.domain.scheduleToSave
import erp.access.domain.sectorMinutes
import erp.access.domain.sectorWindows
import erp.access.domain.teamChanges
import erp.access.domain.validateSchedule
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** O horário da equipe: as horas de um dia, a vigência e as recusas, sem banco. */
@Tag("unit")
class TeamScheduleTest {
    private val monday = LocalDate.of(2026, 12, 7)
    private val today = LocalDate.of(2026, 12, 15)
    private val weekdays = setOf(1, 2, 3, 4, 5)
    private val team = UUID.randomUUID()

    private fun shift(
        days: Set<Int> = weekdays,
        start: String = "07:00",
        end: String = "17:00",
        rest: Int = 90,
        breakAt: String? = if (rest > 0) "11:30" else null,
    ) = Shift(days, LocalTime.parse(start), LocalTime.parse(end), rest, breakAt?.let(LocalTime::parse))

    private fun window(start: String, end: String) = WorkWindow(LocalTime.parse(start), LocalTime.parse(end))

    private fun schedule(vararg shifts: Shift, since: LocalDate = monday, stations: Int = 1) =
        TeamSchedule(since, stations, shifts.toList())

    private fun input(schedule: TeamSchedule?, sector: String = "corte") = TeamInput("Corte A", sector, schedule = schedule)

    private fun saved(schedule: TeamSchedule?) = AdminTeam(team, "Corte A", "corte", emptySet(), emptySet(), 1, schedule = schedule)

    private fun refusal(schedule: TeamSchedule) = assertThrows<DomainError.Invalid> { input(schedule).validateSchedule(today) }.message

    @Test fun sevenToFiveWithNinetyMinutesOffIsEightAndAHalfHours() {
        assertEquals(510, shift().minutes())
        assertEquals(510, schedule(shift()).minutesOn(monday))
        assertEquals(0, schedule(shift()).minutesOn(monday.plusDays(5)))
    }

    @Test fun stationsMultiplyTheHoursOfTheDayInItsOwnRow() {
        val week = schedule(shift(), shift(setOf(6), "07:00", "12:00", 0), stations = 3)
        assertEquals(listOf(1530L, 900L, 0L), listOf(0L, 5L, 6L).map { week.minutesOn(monday.plusDays(it)) })
    }

    @Test fun theScheduleIsAcceptedUpToItsLimits() {
        val shifts = arrayOf(shift(setOf(1), "00:00", "23:59", 0), shift(setOf(7), "07:00", "07:02", 1, "07:01"))
        val full = schedule(*shifts, since = today, stations = 999)
        input(full).validateSchedule(today)
        input(schedule()).validateSchedule(today)
        input(null).validateSchedule(today)
    }

    @Test fun eachRefusalSaysWhatToFix() {
        assertEquals("Marque ao menos um dia do horário", refusal(schedule(shift(emptySet()))))
        assertEquals("Marque ao menos um dia do horário", refusal(schedule(shift(setOf(0)))))
        assertEquals("Marque ao menos um dia do horário", refusal(schedule(shift(setOf(8)))))
        assertEquals("A saída vem depois da entrada", refusal(schedule(shift(start = "22:00", end = "06:00"))))
        assertEquals("A saída vem depois da entrada", refusal(schedule(shift(end = "07:00"))))
        assertEquals("O intervalo tem de ser menor que o turno", refusal(schedule(shift(rest = 600))))
        assertEquals("O intervalo tem de ser menor que o turno", refusal(schedule(shift(rest = -1))))
        assertEquals("Um dia só pode estar em um horário", refusal(schedule(shift(), shift(setOf(5, 6)))))
        assertEquals("Informe de 1 a 999 postos", refusal(schedule(shift(), stations = 0)))
        assertEquals("Informe de 1 a 999 postos", refusal(schedule(shift(), stations = 1000)))
        assertEquals("Informe uma data entre 01/01/2000 e hoje", refusal(schedule(shift(), since = today.plusDays(1))))
    }

    @Test fun eachDayUsesTheScheduleInForceInTheSectorOfThatDay() {
        val other = UUID.randomUUID()
        val history = listOf(
            SectorSchedule(team, "pintura", schedule(shift(), since = monday.plusDays(2))),
            SectorSchedule(team, "corte", schedule(shift(rest = 60), since = monday.minusDays(30))),
            SectorSchedule(team, "pintura", schedule(since = monday.plusDays(4))),
            SectorSchedule(other, "corte", schedule(shift(), since = monday.plusDays(1), stations = 2)),
        )
        assertEquals(
            mapOf(
                "corte" to mapOf(
                    monday to 540L,
                    monday.plusDays(1) to 540L + 1020L,
                    monday.plusDays(2) to 1020L,
                    monday.plusDays(3) to 1020L,
                    monday.plusDays(4) to 1020L,
                ),
                "pintura" to mapOf(monday.plusDays(2) to 510L, monday.plusDays(3) to 510L),
            ),
            sectorMinutes(history, monday, monday.plusDays(4)),
        )
    }

    @Test fun aScheduledSectorStaysInTheAnswerOnADayOff() {
        val sunday = monday.plusDays(6)
        assertEquals(
            mapOf("corte" to mapOf(sunday to 0L)),
            sectorMinutes(listOf(SectorSchedule(team, "corte", schedule(shift()))), sunday, sunday),
        )
        assertEquals(
            emptyMap<String, Any>(),
            sectorMinutes(listOf(SectorSchedule(team, "corte", schedule(shift()))), today.minusYears(1), monday.minusDays(1)),
        )
    }

    @Test fun theScheduleIsSavedWhenInformedAndMovesWithTheSector() {
        val current = schedule(shift(), stations = 2)
        assertNull(input(null).scheduleToSave(null, today))
        assertNull(input(null).scheduleToSave(saved(current), today))
        assertNull(input(null, "pintura").scheduleToSave(saved(null), today))
        assertEquals(current.copy(since = today), input(null, "pintura").scheduleToSave(saved(current), today))
        assertEquals(current, input(current, "pintura").scheduleToSave(saved(schedule(shift(rest = 60))), today))
        assertEquals(TeamSchedule(today, 2, emptyList()), current.endedOn(today))
    }

    /** Corte até dia 8, Pintura desde o dia 9, com uma correção no dia 11; outra equipe não conta. */
    @Test fun aCorrectedPastDateKeepsEachDayInItsSector() {
        fun since(day: LocalDate, sector: String, rest: Int = 90, of: UUID = team) =
            SectorSchedule(of, sector, schedule(shift(rest = rest), since = day))

        val moved = monday.plusDays(2)
        val history = listOf(
            since(moved.plusDays(2), "pintura", 30),
            since(moved, "pintura"),
            since(monday, "corte"),
            since(monday.plusDays(1), "lixa", of = UUID.randomUUID()),
        )
        fun corrected(day: LocalDate) = since(day, "pintura", 60).keepingSectorsOf(history)
        assertEquals(listOf(since(monday.plusDays(1), "corte", 60), since(moved, "pintura", 60)), corrected(monday.plusDays(1)))
        assertEquals(listOf(since(monday, "corte", 60), since(moved, "pintura", 60)), corrected(monday))
        assertEquals(listOf(since(monday.minusDays(9), "corte", 60), since(moved, "pintura", 60)), corrected(monday.minusDays(9)))
        assertEquals(listOf(since(moved, "pintura", 60)), corrected(moved))
        assertEquals(listOf(since(today, "pintura", 60)), corrected(today))
        assertEquals(listOf(since(monday, "pintura")), since(monday, "pintura").keepingSectorsOf(emptyList()))
    }

    @Test fun aRepeatedCreationNeedsTheSameSchedule() {
        val current = schedule(shift())
        assertTrue(saved(current).replays(input(current)))
        assertTrue(saved(null).replays(input(null)))
        assertFalse(saved(null).replays(input(current)))
        assertFalse(saved(current).replays(input(current.copy(stations = 2))))
    }

    @Test fun theHistoryTellsTheScheduleChange() {
        val before = schedule(shift(), shift(setOf(6), "07:00", "12:00", 0))
        val after = schedule(shift(setOf(1, 3), rest = 60), since = today, stations = 2)
        assertEquals("", teamChanges(saved(before), input(before)))
        assertEquals("", teamChanges(saved(before), input(null)))
        assertEquals(
            "schedule=2026-12-07|1|12345 07:00 17:00 90 11:30,6 07:00 12:00 0 → 2026-12-15|2|13 07:00 17:00 60 11:30",
            teamChanges(saved(before), input(after)),
        )
        assertEquals("schedule= → 2026-12-07|1|", teamChanges(saved(null), input(schedule())))
    }

    @Test fun theBreakStartSplitsTheShiftInTwoWindows() {
        assertEquals(listOf(window("07:00", "11:30"), window("13:00", "17:00")), shift().windows())
        assertEquals(listOf(window("08:00", "17:00")), shift(start = "07:00", rest = 60, breakAt = "07:00").windows())
        assertEquals(listOf(window("07:00", "16:00")), shift(rest = 60, breakAt = "16:00").windows())
    }

    @Test fun aShiftSavedBeforeHasItsBreakInTheMiddle() {
        assertEquals(listOf(window("07:00", "11:15"), window("12:45", "17:00")), shift(breakAt = null).windows())
    }

    @Test fun aShiftWithoutBreakIsOneWindow() {
        assertEquals(listOf(window("07:00", "17:00")), shift(rest = 0).windows())
        assertEquals(listOf(window("07:00", "17:00")), shift(rest = 0, breakAt = "11:30").windows())
    }

    @Test fun theBreakNeedsItsStartAndFitsTheShift() {
        assertEquals("Informe o início do intervalo", refusal(schedule(shift(breakAt = null))))
        assertEquals("O intervalo fica dentro do turno", refusal(schedule(shift(breakAt = "06:59"))))
        assertEquals("O intervalo fica dentro do turno", refusal(schedule(shift(breakAt = "15:31"))))
        input(schedule(shift(breakAt = "07:00"))).validateSchedule(today)
        input(schedule(shift(breakAt = "15:30"))).validateSchedule(today)
        input(schedule(shift(rest = 0, breakAt = "23:00"))).validateSchedule(today)
    }

    @Test fun sectorWindowsUseTheScheduleOfEachDayInThatSector() {
        val other = UUID.randomUUID()
        val history = listOf(
            SectorSchedule(team, "corte", schedule(shift(setOf(1, 2), rest = 0), since = monday.minusDays(30))),
            SectorSchedule(team, "corte", schedule(shift(setOf(2)), since = monday.plusDays(1))),
            SectorSchedule(UUID.randomUUID(), "pintura", schedule(shift(setOf(1, 2, 3)), since = monday)),
            SectorSchedule(other, "corte", schedule(shift(setOf(1, 3), "06:00", "14:00", 0), since = monday.minusDays(1))),
        )
        val tuesday = monday.plusDays(1)
        assertEquals(
            mapOf(
                monday to listOf(window("06:00", "14:00"), window("07:00", "17:00")),
                tuesday to listOf(window("07:00", "11:30"), window("13:00", "17:00")),
                monday.plusDays(2) to listOf(window("06:00", "14:00")),
                monday.plusDays(3) to emptyList(),
            ),
            sectorWindows(history, "corte", monday, monday.plusDays(3)),
        )
        assertEquals(emptyMap<LocalDate, List<WorkWindow>>(), sectorWindows(history, "lixa", monday, monday.plusDays(3)))
    }

    @Test fun aDayOffInASectorWithScheduleHasAnEmptyListAndDaysBeforeTheFirstScheduleAreOut() {
        val history = listOf(SectorSchedule(team, "corte", schedule(shift(setOf(1)), since = monday)))
        val sunday = monday.minusDays(1)
        assertEquals(
            mapOf(monday to listOf(window("07:00", "11:30"), window("13:00", "17:00")), monday.plusDays(1) to emptyList()),
            sectorWindows(history, "corte", sunday, monday.plusDays(1)),
        )
    }
}
