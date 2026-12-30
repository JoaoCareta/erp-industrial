package erp

import erp.productivity.api.OrderSheet
import erp.productivity.api.Reporter
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.domain.SectorProductivity
import erp.productivity.domain.Stop
import erp.productivity.domain.WorkedPeriod
import erp.shared.kernel.Quantity
import erp.shared.kernel.StepTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.util.UUID

/** A conta da Produtividade: o que cada setor produziu, em minutos da ficha, contra as horas das equipes dele. */
@Tag("unit")
class WorkedPeriodTest {
    private val monday = LocalDate.of(2026, 12, 7)
    private val tuesday = monday.plusDays(1)
    private val names = mapOf("laser" to "Corte a Laser", "pintura" to "Pintura", "acabamento" to "Área de acabamento")
    private val stage = StageKey(OrderSheet(UUID(0, 1), 1), StepTarget.Piece(0, 0))

    private fun step(index: Int) = stage.copy(target = StepTarget.Piece(0, index))

    /** Quem apontou e em que dia não mudam a conta do setor. */
    private fun done(stage: StageKey, sectorId: String?, good: Long, lost: Long) =
        StageDone(stage, sectorId, good, lost, Reporter("conta", "Pessoa"), monday)

    private fun minutes(text: String) = Quantity.of(BigDecimal(text))

    /** O laser com 8 h por dia e 240 peças de 1,50 min: 6 h produzidas. */
    private fun period(
        done: List<StageDone> = listOf(done(stage, "laser", 240, 3)),
        times: Map<StageKey, Quantity> = mapOf(stage to minutes("1.50")),
        hours: Map<String, Map<LocalDate, Long>> = mapOf("laser" to mapOf(monday to 480L)),
        stops: List<Stop> = emptyList(),
        activeDays: Set<LocalDate> = setOf(monday),
    ) = WorkedPeriod(done, times, hours, stops, activeDays)

    private fun laser(period: WorkedPeriod) = period.sectors(names).single { it.sectorId == "laser" }

    @Test fun eachColumnComesFromItsSource() {
        val work = period(stops = listOf(Stop("laser", monday, 60)))
        assertEquals(SectorProductivity("laser", "Corte a Laser", 240, 3, 480, 60, 420, 360, 86, 0, 0), laser(work))
    }

    @Test fun sixHoursOutOfEightAreSeventyFivePercent() = assertEquals(75L, laser(period()).percent)

    /** Duas manutenções no mesmo dia não passam do turno, e a sobra de um dia não desconta do outro. */
    @Test fun aStopIsCappedByTheHoursOfItsDay() {
        val stops = listOf(Stop("laser", monday, 300), Stop("laser", monday, 300), Stop("laser", tuesday, 60))
        val hours = mapOf("laser" to mapOf(monday to 480L, tuesday to 480L))
        val row = laser(period(hours = hours, stops = stops, activeDays = setOf(monday, tuesday)))
        assertEquals(listOf(960L, 540L, 420L), listOf(row.teamMinutes, row.stoppedMinutes, row.availableMinutes))
    }

    /** Feriado: ninguém apontou na fábrica, e as horas e as paradas do dia ficam fora da conta. */
    @Test fun aDayWithoutReportsHasNoHours() {
        val hours = mapOf("laser" to mapOf(monday to 480L, tuesday to 480L))
        val work = period(hours = hours, stops = listOf(Stop("laser", tuesday, 60)))
        val row = laser(work)
        assertEquals(listOf(480L, 0L, 75L), listOf(row.teamMinutes, row.stoppedMinutes, row.percent))
        assertEquals(listOf(tuesday), work.discountedDays(tuesday.plusDays(1)))
    }

    /** Hoje ainda está em andamento, o futuro não chegou e a folga não tinha hora a descontar. */
    @Test fun onlyPastWorkDaysAreDiscounted() {
        val days = mapOf(monday to 480L, tuesday to 480L, tuesday.plusDays(1) to 0L, tuesday.plusDays(2) to 480L)
        val hours = mapOf("laser" to days, "pintura" to mapOf(tuesday to 60L))
        val work = period(hours = hours, activeDays = emptySet())
        assertEquals(listOf(monday), work.discountedDays(tuesday))
        assertEquals(listOf(monday, tuesday), work.discountedDays(tuesday.plusDays(2)))
    }

    @Test fun piecesWithoutTimeAreCountedApart() {
        val done = listOf(done(stage, "laser", 240, 0), done(step(1), "laser", 50, 0), done(step(2), "laser", 7, 9))
        val row = laser(period(done = done, times = mapOf(stage to minutes("1.50"), step(1) to Quantity.ZERO)))
        assertEquals(listOf(297L, 9L, 57L, 360L), listOf(row.good, row.lost, row.untimed, row.producedMinutes))
    }

    @Test fun aSectorWithoutScheduleHasNoPercent() {
        val row = laser(period(hours = emptyMap(), stops = listOf(Stop("laser", monday, 60))))
        assertEquals(listOf(null, 0L, null, null), listOf(row.teamMinutes, row.stoppedMinutes, row.availableMinutes, row.percent))
        assertEquals(360L, row.producedMinutes)
    }

    /** Horário cadastrado só a partir de terça: o feito na segunda entra sem horas, e a folga com horário não é falta dele. */
    @Test fun daysBeforeTheScheduleAreCounted() {
        val sunday = monday.minusDays(1)
        val hours = mapOf("laser" to mapOf(tuesday to 480L, sunday to 0L))
        assertEquals(1, laser(period(hours = hours, activeDays = setOf(sunday, monday, tuesday))).unscheduledDays)
        assertEquals(0, laser(period()).unscheduledDays)
    }

    @Test fun noHoursLeftHasNoPercent() {
        val row = laser(period(stops = listOf(Stop("laser", monday, 480))))
        assertEquals(0L, row.availableMinutes)
        assertNull(row.percent)
    }

    @Test fun overOneHundredStaysAsItIs() {
        assertEquals(150L, laser(period(done = listOf(done(stage, "laser", 480, 0)))).percent)
    }

    /** O corte divide os minutos por placa: 1 ÷ 3 de minuto em 1.440 peças são 480 minutos, e não 475. */
    @Test fun repeatingDecimalsLoseNothing() {
        val third = Quantity.of(BigDecimal.ONE.divide(BigDecimal(3), MathContext.DECIMAL128))
        val row = laser(period(done = listOf(done(stage, "laser", 1440, 0)), times = mapOf(stage to third)))
        assertEquals(listOf(480L, 100L), listOf(row.producedMinutes, row.percent))
    }

    /** A etapa de setor excluído soma à parte, no fim da lista, sem porcentagem. */
    @Test fun theSectorlessRowComesLastWithoutPercent() {
        val done = listOf(done(stage, null, 10, 1), done(stage, "pintura", 5, 0), done(stage, "acabamento", 5, 0))
        val rows = period(done = done).sectors(names)
        assertEquals(listOf("Área de acabamento", "Corte a Laser", "Pintura", null), rows.map { it.sector })
        assertEquals(SectorProductivity(null, null, 10, 1, null, 0, null, 15, null, 0, 1), rows.last())
    }

    /** A parada aparece mesmo sem produção; a de setor que a fábrica já não tem não abre linha. */
    @Test fun aStoppedSectorHasItsRowAndARemovedOneDoesNot() {
        val stops = listOf(Stop("pintura", monday, 30), Stop("extinto", monday, 30))
        assertEquals(listOf("laser", "pintura"), period(stops = stops).sectors(names).map { it.sectorId })
    }
}
