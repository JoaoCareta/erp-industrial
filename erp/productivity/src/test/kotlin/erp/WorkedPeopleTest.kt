package erp

import erp.productivity.api.OrderSheet
import erp.productivity.api.Reporter
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.domain.PersonOutput
import erp.productivity.domain.PersonProductivity
import erp.productivity.domain.SectorOutput
import erp.productivity.domain.WorkedPeople
import erp.productivity.domain.WorkedPeriod
import erp.shared.kernel.Quantity
import erp.shared.kernel.StepTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** O total de cada pessoa no período (ADR 0024): a soma do que ela apontou, por conta e por setor da etapa. */
@Tag("unit")
class WorkedPeopleTest {
    private val monday = LocalDate.of(2026, 12, 7)
    private val tuesday = monday.plusDays(1)
    private val names = mapOf("laser" to "Corte a Laser", "pintura" to "Pintura", "acabamento" to "Área de acabamento")
    private val cut = StageKey(OrderSheet(UUID(0, 1), 1), StepTarget.Piece(0, 0))
    private val paint = cut.copy(target = StepTarget.Piece(0, 1))
    private val times = mapOf(cut to minutes("1.50"), paint to minutes("0.50"))
    private val first = Reporter("conta-1", "Pessoa Um")
    private val second = Reporter("conta-2", "Pessoa Dois")

    private fun minutes(text: String) = Quantity.of(BigDecimal(text))

    private fun done(
        person: Reporter,
        good: Long,
        lost: Long = 0,
        day: LocalDate = monday,
        stage: StageKey = cut,
        sector: String? = "laser",
        worked: Long? = 0,
        typed: Boolean = false,
    ) = StageDone(stage, sector, good, lost, person, day, worked, typed)

    private fun painted(person: Reporter, good: Long, lost: Long = 0, worked: Long? = 0) =
        done(person, good, lost, stage = paint, sector = "pintura", worked = worked)

    private fun rows(vararg done: StageDone, times: Map<StageKey, Quantity> = this.times) = WorkedPeople(done.toList(), times).rows(names)

    /** 530 ÷ 4 = 132,5 → 133 por dia; 530 × 2,50 min = 1.325 min. */
    @Test fun theAverageRoundsHalfUp() {
        val days = (0L..3L).map { monday.plusDays(it) }
        val work = days.map { done(first, 130, day = it) } + done(first, 10, 14, days.last())
        val row = rows(*work.toTypedArray(), times = mapOf(cut to minutes("2.50"))).single()
        assertEquals(PersonOutput(530, 14, 4, 133, 1325, 0), row.output)
        assertEquals(listOf(4L, 133L), listOf(row.output.days.toLong(), row.output.averagePerDay))
    }

    /** O dia em que a pessoa passou por dois setores conta uma vez no total dela, e uma em cada setor. */
    @Test fun aDayInTwoSectorsCountsOnce() {
        val row = rows(done(first, 100), painted(first, 60), done(first, 40, day = tuesday)).single()
        val sectors = listOf(
            SectorOutput("laser", "Corte a Laser", PersonOutput(140, 0, 2, 70, 210, 0)),
            SectorOutput("pintura", "Pintura", PersonOutput(60, 0, 1, 60, 30, 0)),
        )
        assertEquals(PersonProductivity("conta-1", "Pessoa Um", PersonOutput(200, 0, 2, 100, 240, 0), sectors), row)
    }

    @Test fun onlyLossesHaveZeroAverage() = assertEquals(PersonOutput(0, 5, 1, 0, 0, 0), rows(done(first, 0, 5)).single().output)

    /** A etapa com tempo zero na ficha e a versão que a fábrica não tem contam nas boas, e não no tempo. */
    @Test fun piecesWithoutTimeAreCountedApart() {
        val dry = cut.copy(target = StepTarget.Piece(0, 2))
        val work = arrayOf(done(first, 100), done(first, 50, stage = paint), done(first, 7, stage = dry))
        val row = rows(*work, times = mapOf(cut to minutes("1.50"), paint to Quantity.ZERO)).single()
        assertEquals(PersonOutput(157, 0, 1, 157, 150, 57), row.output)
        assertEquals(57L, row.output.untimed)
    }

    /** Os segundos de cada etapa somam antes de arredondar: 3 × 0,50 min em dois setores são 3 min, e não 2 + 2. */
    @Test fun theMinutesRoundOnlyAtTheEnd() {
        val row = rows(done(first, 3, stage = paint), painted(first, 3)).single()
        assertEquals(listOf(3L, 2L, 2L), listOf(row.output.producedMinutes) + row.sectors.map { it.output.producedMinutes })
    }

    /** A ordem dos homônimos não depende da ordem em que o banco devolve os apontamentos. */
    @Test fun sameNameDifferentAccountsAreTwoRows() {
        val rows = rows(done(second.copy(name = first.name), 20), done(first, 10))
        assertEquals(listOf("conta-1" to 10L, "conta-2" to 20L), rows.map { it.id to it.output.good })
    }

    /** Pelo primeiro setor da pessoa, depois pelo nome, sem diferenciar acento; quem só tem etapa sem setor, no fim. */
    @Test fun rowsComeBySectorThenNameWithTheSectorlessLast() {
        fun person(name: String) = Reporter("conta $name", name)
        val rows = rows(
            done(person("Ana"), 1, sector = null),
            painted(person("Bia"), 1),
            done(person("Caio"), 1, sector = null),
            done(person("Caio"), 1),
            done(person("Érica"), 1),
            done(person("Fábio"), 1),
            done(person("Zeca"), 1, sector = "acabamento"),
        )
        assertEquals(listOf("Zeca", "Caio", "Érica", "Fábio", "Bia", "Ana"), rows.map { it.name })
        assertEquals(listOf("laser", null), rows.single { it.name == "Caio" }.sectors.map { it.sectorId })
        assertEquals(listOf(SectorOutput(null, null, PersonOutput(1, 0, 1, 1, 2, 0))), rows.last().sectors)
    }

    /** As duas tabelas saem dos mesmos apontamentos: as pessoas de um setor somam a linha dele. */
    @Test fun thePeopleAddUpToTheSector() {
        val work = listOf(done(first, 100, 3), done(second, 40, 2, tuesday), painted(first, 60, 1), done(second, 9, 1, sector = null))
        val sectors = WorkedPeriod(work, times, emptyMap(), emptyList(), setOf(monday, tuesday)).sectors(names)
        val people = WorkedPeople(work, times).rows(names).flatMap { it.sectors }
        for (sector in sectors) {
            val own = people.filter { it.sectorId == sector.sectorId }.map { it.output }
            assertEquals(listOf(sector.good, sector.lost), listOf(own.sumOf { it.good }, own.sumOf { it.lost }), sector.sector)
        }
        assertEquals(listOf("laser", "pintura", null), sectors.map { it.sectorId })
    }

    private fun PersonOutput.time(): List<Long?> = listOf(measuredMinutes, efficiency, typed.toLong(), unmeasured.toLong())

    /** O exemplo da prévia: 405 boas a 2,50 min em 1.160 min medidos são 87%; o apontamento antigo fica fora da conta. */
    @Test fun efficiencyIsWhatTheSheetSaysOverWhatWasMeasured() {
        val work = arrayOf(
            done(first, 200, worked = 700, typed = true),
            done(first, 205, worked = 460, day = tuesday),
            done(first, 5, worked = null),
        )
        val row = rows(*work, times = mapOf(cut to minutes("2.50"))).single()
        assertEquals(PersonOutput(410, 0, 2, 205, 1025, 0, 1160, 87, 1, 1), row.output)
    }

    /** Quem só perdeu peças gastou tempo: ele entra na soma dos minutos da conta, sem produzir nada. */
    @Test fun aReportOnlyOfLossesCountsItsTime() {
        val row = rows(done(first, 100, worked = 100), done(first, 0, 5, worked = 30)).single()
        assertEquals(listOf<Long?>(130L, 115L, 0L, 0L), row.output.time())
    }

    /** O que não tem tempo na ficha conta nos minutos medidos, mas não na eficiência: nem em cima, nem embaixo. */
    @Test fun aStageWithoutTimeInTheSheetStaysOutOfTheEfficiency() {
        val work = arrayOf(done(first, 100, worked = 100), done(first, 50, stage = paint, worked = 60))
        val row = rows(*work, times = mapOf(cut to minutes("1.50"), paint to Quantity.ZERO)).single()
        assertEquals(listOf<Long?>(160L, 150L, 0L, 0L), row.output.time())
        val absent = rows(done(first, 50, stage = paint, worked = 60), times = emptyMap()).single()
        assertEquals(listOf<Long?>(60L, null, 0L, 0L), absent.output.time())
    }

    /** Sem tempo medido, ou com tempo zero (início e apontamento no mesmo minuto), não há eficiência, e nada divide por zero. */
    @Test fun noMeasuredTimeHasNoEfficiency() {
        assertEquals(listOf<Long?>(0L, null, 0L, 1L), rows(done(first, 10, worked = null)).single().output.time())
        assertEquals(listOf<Long?>(0L, null, 1L, 0L), rows(done(first, 10, worked = 0, typed = true)).single().output.time())
    }

    /**
     * R12b: o apontamento de 0 min (início e apontamento no mesmo minuto) conta como medido, mas fica fora da eficiência: os
     * minutos da ficha dele não entram em cima, e o zero não entra embaixo. 100 × 1,50 min em 300 min são 50%, com ou sem ele.
     */
    @Test fun aZeroMinuteReportStaysOutOfTheEfficiency() {
        val row = rows(done(first, 100, worked = 300), done(first, 100, worked = 0)).single()
        assertEquals(listOf<Long?>(300L, 50L, 0L, 0L), row.output.time())
    }

    /** O tempo e a eficiência de cada setor saem só dos apontamentos dele. */
    @Test fun theSectorsHaveTheirOwnEfficiency() {
        val row = rows(done(first, 100, worked = 300), painted(first, 60, worked = 30)).single()
        assertEquals(listOf(330L, 55L), listOf(row.output.measuredMinutes, row.output.efficiency))
        val sectors = row.sectors.map { listOf(it.output.measuredMinutes, it.output.efficiency) }
        assertEquals(listOf(listOf(300L, 50L), listOf(30L, 100L)), sectors)
    }
}
