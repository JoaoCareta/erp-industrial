package erp

import erp.access.domain.AdminTeam
import erp.access.domain.TeamInput
import erp.access.domain.scheduleToSave
import erp.access.domain.teamChanges
import erp.plant.api.Shift
import erp.plant.api.TeamSchedule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** O horário na ficha da equipe: o que se grava, a repetição do envio e a trilha de auditoria, sem banco. */
@Tag("unit")
class TeamRecordScheduleTest {
    private val monday = LocalDate.of(2026, 12, 7)
    private val today = LocalDate.of(2026, 12, 15)

    private fun shift(days: Set<Int> = setOf(1, 2, 3, 4, 5), end: String = "17:00", rest: Int = 90) =
        Shift(days, LocalTime.parse("07:00"), LocalTime.parse(end), rest, if (rest > 0) LocalTime.parse("11:30") else null)

    private fun schedule(vararg shifts: Shift, since: LocalDate = monday, stations: Int = 1) =
        TeamSchedule(since, stations, shifts.toList())

    private fun input(schedule: TeamSchedule?, sector: String = "corte") = TeamInput("Corte A", sector, schedule = schedule)

    private fun saved(schedule: TeamSchedule?) =
        AdminTeam(UUID.randomUUID(), "Corte A", "corte", emptySet(), emptySet(), 1, schedule = schedule)

    @Test fun theScheduleIsSavedWhenInformedAndMovesWithTheSector() {
        val current = schedule(shift(), stations = 2)
        assertNull(input(null).scheduleToSave(null, today))
        assertNull(input(null).scheduleToSave(saved(current), today))
        assertNull(input(null, "pintura").scheduleToSave(saved(null), today))
        assertEquals(current.copy(since = today), input(null, "pintura").scheduleToSave(saved(current), today))
        assertEquals(current, input(current, "pintura").scheduleToSave(saved(schedule(shift(rest = 60))), today))
    }

    @Test fun aRepeatedCreationNeedsTheSameSchedule() {
        val current = schedule(shift())
        assertTrue(saved(current).replays(input(current)))
        assertTrue(saved(null).replays(input(null)))
        assertFalse(saved(null).replays(input(current)))
        assertFalse(saved(current).replays(input(current.copy(stations = 2))))
    }

    @Test fun theHistoryTellsTheScheduleChange() {
        val before = schedule(shift(), shift(setOf(6), "12:00", 0))
        val after = schedule(shift(setOf(1, 3), rest = 60), since = today, stations = 2)
        assertEquals("", teamChanges(saved(before), input(before)))
        assertEquals("", teamChanges(saved(before), input(null)))
        assertEquals(
            "schedule=2026-12-07|1|12345 07:00 17:00 90 11:30,6 07:00 12:00 0 → 2026-12-15|2|13 07:00 17:00 60 11:30",
            teamChanges(saved(before), input(after)),
        )
        assertEquals("schedule= → 2026-12-07|1|", teamChanges(saved(null), input(schedule())))
    }
}
