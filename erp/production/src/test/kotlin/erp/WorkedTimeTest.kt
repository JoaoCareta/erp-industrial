package erp

import erp.plant.api.WorkWindow
import erp.production.api.OrderPiece
import erp.production.api.StageSectors
import erp.production.domain.PlantHours
import erp.production.domain.ProductionOrder
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StageStart
import erp.production.domain.WORKED_MINUTES_MAX
import erp.production.domain.Worked
import erp.production.domain.WorkedTime
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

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

    private fun report(reversed: Boolean) = StageReport(UUID.randomUUID(), 0, 0, 4, emptyList(), null, Instant.EPOCH, reversed = reversed)

    @Test
    fun aReversedReportHasNoTimeToCorrect() {
        val conflict = assertThrows<DomainError.Conflict> { WorkedTime.correction(report(reversed = true), 90) }
        assertEquals("Apontamento estornado não tem tempo a corrigir", conflict.message)
        assertEquals(90L, WorkedTime.correction(report(reversed = false), 90))
        rejects("Informe um tempo de 1 min a 99 h 59") { WorkedTime.correction(report(reversed = false), 0) }
    }

    @Test
    fun aKeyAlreadyUsedRepeatsOnlyWithTheSameData() {
        val report = UUID.randomUUID()
        assertEquals(false, WorkedTime.repeats(null, report, 90))
        assertEquals(true, WorkedTime.repeats(report to 90L, report, 90))
        val message = "Chave de correção reutilizada com outros dados"
        assertEquals(message, assertThrows<DomainError.Conflict> { WorkedTime.repeats(report to 90L, report, 100) }.message)
        assertEquals(message, assertThrows<DomainError.Conflict> { WorkedTime.repeats(report to 90L, UUID.randomUUID(), 90) }.message)
    }

    @Test
    fun aReportOutsideTheOrderIsNotFound() {
        assertEquals("Apontamento ausente nesta OS", assertThrows<DomainError.NotFound> { WorkedTime.correction(null, 90) }.message)
    }

    private val released = Instant.parse("2026-12-14T10:00:00Z")
    private val order = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "CR1", "Carrinho", 1, 10, released, released,
        listOf(OrderPiece("Roda", 4, listOf(RouteStep("Corte", "cut"), RouteStep("Pintura"), RouteStep("Solda", "gone")))),
        emptyList(),
        productSteps = listOf(RouteStep("Embalagem", "pack")),
    )
    private val ana = Actor("realm", "ana")
    private val bia = Actor("realm", "bia")

    private fun start(piece: Int, step: Int, since: LocalDateTime, who: Actor = ana) =
        StageStart(UUID.randomUUID(), piece, step, who, who.subject, since)

    /** Os setores da fábrica: Corte, Embalagem e Solda (a etapa "Solda" guarda o id `gone`, de um setor apagado). */
    private val sectors = StageSectors(listOf("cut" to "Corte", "pack" to "Embalagem", "weld" to "Solda"))

    /** Quantas vezes o fechamento leu os setores da fábrica. */
    private var sectorReads = 0

    /** O fechamento do apontamento de Ana, com os trechos [windows] e a lista dos pedidos de trechos que ele fez. */
    private fun close(
        open: List<StageStart>,
        command: StageCommand,
        at: LocalDateTime,
        zone: ZoneId = utc,
        windows: Map<LocalDate, List<WorkWindow>> = emptyMap(),
        of: ProductionOrder = order,
    ): Triple<StageStart?, Worked, List<Triple<String, LocalDate, LocalDate>>> {
        val asked = mutableListOf<Triple<String, LocalDate, LocalDate>>()
        val hours = PlantHours(zone, { sectors.also { sectorReads++ } }) { sector, from, until ->
            asked += Triple(sector, from, until)
            windows
        }
        val (start, worked) = WorkedTime.close(of, open, ana, command, at, hours)
        return Triple(start, worked, asked)
    }

    /** Foco 4: só o início de quem aponta, naquela peça e etapa, fecha; o de outra pessoa ou de outra etapa fica aberto. */
    @Test
    fun theReportClosesOnlyTheStartOfWhoReportsInThatStage() {
        val since = at(monday, 8, 12)
        val mine = start(0, 0, since)
        val others = listOf(start(0, 0, since.minusHours(1), bia), start(0, 1, since.minusHours(1)), start(1, 0, since.minusHours(1)))

        val (closed, worked, asked) = close(others + mine, StageCommand(0, 0, 1, typedMinutes = 5000), at(monday, 9, 37))

        assertEquals(mine, closed)
        assertEquals(Worked(since, 85L, false), worked)
        assertEquals(listOf(Triple("cut", monday, monday)), asked)
    }

    /** Foco 1: das 16h10 às 9h15 do dia seguinte, no turno das 7h às 17h com almoço, só os trechos do setor da etapa contam. */
    @Test
    fun theClockCountsOnlyTheShiftsOfTheStageSector() {
        val day = listOf(WorkWindow(LocalTime.of(7, 0), LocalTime.of(11, 30)), WorkWindow(LocalTime.of(13, 0), LocalTime.of(17, 0)))
        val since = LocalDateTime.of(2026, 12, 14, 19, 10)

        val windows = mapOf(monday to day, tuesday to day)

        val report = LocalDateTime.of(2026, 12, 15, 12, 15)

        val (_, worked, asked) = close(listOf(start(0, 0, since)), StageCommand(0, 0, 1), report, saoPaulo, windows)

        assertEquals(Worked(since, 185L, false), worked)
        assertEquals(listOf(Triple("cut", monday, tuesday)), asked)
    }

    /** Os dias dos trechos são os da fábrica: 1h UTC de terça ainda é segunda em São Paulo. */
    @Test
    fun theShiftsAreAskedFromTheFactoryDays() {
        val (_, _, asked) = close(
            listOf(start(1, 0, LocalDateTime.of(2026, 12, 15, 1, 0))),
            StageCommand(1, 0, 1),
            LocalDateTime.of(2026, 12, 16, 2, 0),
            saoPaulo,
        )

        assertEquals(listOf(Triple("pack", monday, tuesday)), asked)
    }

    @Test
    fun aStageWithoutSectorCountsTheWholeClock() {
        val since = at(monday, 22)

        val (_, worked, asked) = close(listOf(start(0, 1, since)), StageCommand(0, 1, 1), at(tuesday, 2, 30))

        assertEquals(Worked(since, 270L, false), worked)
        assertEquals(emptyList<Triple<String, LocalDate, LocalDate>>(), asked)
    }

    /** Foco 1 na OS antiga: a etapa só com o nome do setor é do setor, como no Kanban e na produtividade, e corta pelos trechos. */
    @Test
    fun aStageNamedAfterASectorCountsItsShifts() {
        val old = order.copy(pieces = listOf(OrderPiece("Roda", 4, listOf(RouteStep("corte ")))))
        val since = at(monday, 16, 10)
        val day = listOf(WorkWindow(LocalTime.of(7, 0), LocalTime.of(11, 30)), WorkWindow(LocalTime.of(13, 0), LocalTime.of(17, 0)))
        val windows = mapOf(monday to day, tuesday to day)

        val (_, worked, asked) = close(listOf(start(0, 0, since)), StageCommand(0, 0, 1), at(tuesday, 9, 15), windows = windows, of = old)

        assertEquals(Worked(since, 185L, false), worked)
        assertEquals(listOf(Triple("cut", monday, tuesday)), asked)
    }

    /** O `sectorId` que não é de um setor da fábrica (apagado ou de outra fábrica) cai no nome da etapa. */
    @Test
    fun anUnknownSectorIdFallsBackToTheStageName() {
        val (_, _, asked) = close(listOf(start(0, 2, at(monday, 8))), StageCommand(0, 2, 1), at(monday, 9))

        assertEquals(listOf(Triple("weld", monday, monday)), asked)
    }

    /** Sem início de Ana na etapa, vale o tempo informado e o horário do setor nem é lido. */
    @Test
    fun withoutItsOwnStartTheReportTakesTheTypedTime() {
        val open = listOf(start(0, 0, at(monday, 8), bia))

        val (closed, worked, asked) = close(open, StageCommand(0, 0, 1, typedMinutes = 90), at(monday, 10))

        assertNull(closed)
        assertEquals(Worked(null, 90L, true), worked)
        assertEquals(emptyList<Triple<String, LocalDate, LocalDate>>(), asked)
        assertEquals(0, sectorReads)
        rejects("Informe quanto tempo levou") { close(open, StageCommand(0, 0, 1), at(monday, 10)) }
    }
}
