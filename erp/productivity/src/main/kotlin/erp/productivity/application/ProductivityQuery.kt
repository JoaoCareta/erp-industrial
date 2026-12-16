package erp.productivity.application

import erp.access.api.PlantDirectory
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.access.api.SectorHours
import erp.productivity.api.StageOutput
import erp.productivity.api.StageTimes
import erp.productivity.domain.SectorProductivity
import erp.productivity.domain.WorkedPeriod
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/** Um intervalo de dias da fábrica, de até 1 ano. */
data class WorkRange(val from: LocalDate, val until: LocalDate) {
    init {
        BusinessDate.period(from, until)
        BusinessDate.ordered(from, until)
    }
}

/**
 * A produtividade de um período. [discountedDays] são os dias de trabalho sem nenhum apontamento na fábrica, que não contaram
 * horas, e [today] é o dia da fábrica, ainda em andamento.
 */
data class ProductivityReport(val rows: List<SectorProductivity>, val discountedDays: List<LocalDate>, val today: LocalDate)

/** Quem alcança alguns setores só recebe as linhas, as horas e as paradas deles. */
@Service
class ProductivityQuery(
    private val output: StageOutput,
    private val times: StageTimes,
    private val maintenance: MaintenanceRepository,
    private val hours: SectorHours,
    private val sectors: PlantSectors,
    private val directory: PlantDirectory,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(plant: PlantId, scope: RecordScope, range: WorkRange): ProductivityReport {
        val everything = output.done(plant, range.from, range.until)
        val done = everything.filter { scope.reaches(it.sectorId) }
        val period = WorkedPeriod(
            done,
            times.minutes(scope.group, done.map { it.stage.sheet }.toSet()),
            hours.minutes(plant, range.from, range.until).filterKeys(scope::allows),
            maintenance.stops(plant, range).filter { scope.allows(it.sectorId) },
            everything.map { it.day }.toSet(),
        )
        val today = directory.today(plant)
        return ProductivityReport(
            period.sectors(sectors.sectors(plant).associate { it.id to it.name }),
            period.discountedDays(today),
            today,
        )
    }
}
