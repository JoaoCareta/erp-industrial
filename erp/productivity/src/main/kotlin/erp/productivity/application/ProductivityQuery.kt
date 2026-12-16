package erp.productivity.application

import erp.access.api.PlantDirectory
import erp.access.api.PlantSectors
import erp.access.api.RecordScope
import erp.access.api.SectorHours
import erp.productivity.api.PersonReport
import erp.productivity.api.StageOutput
import erp.productivity.api.StageTimes
import erp.productivity.domain.PersonProductivity
import erp.productivity.domain.SectorProductivity
import erp.productivity.domain.WorkedPeople
import erp.productivity.domain.WorkedPeriod
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Page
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
 * horas, e [today] é o dia da fábrica, ainda em andamento. [people] é nulo para quem não vê os nomes.
 */
data class ProductivityReport(
    val rows: List<SectorProductivity>,
    val people: List<PersonProductivity>?,
    val discountedDays: List<LocalDate>,
    val today: LocalDate,
)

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
    /** [people] é onde a pessoa vê os nomes, dentro do que ela já alcança em [scope]. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(plant: PlantId, scope: RecordScope, people: RecordScope, range: WorkRange): ProductivityReport {
        val everything = output.done(plant, range.from, range.until)
        val done = everything.filter { scope.reaches(it.sectorId) }
        val minutes = times.minutes(scope.group, done.map { it.stage.sheet }.toSet())
        val names = sectors.sectors(plant).associate { it.id to it.name }
        val period = WorkedPeriod(
            done,
            minutes,
            hours.minutes(plant, range.from, range.until).filterKeys(scope::allows),
            maintenance.stops(plant, range).filter { scope.allows(it.sectorId) },
            everything.map { it.day }.toSet(),
        )
        val today = directory.today(plant)
        return ProductivityReport(
            period.sectors(names),
            if (people.granted) WorkedPeople(done.filter { people.reaches(it.sectorId) }, minutes).rows(names) else null,
            period.discountedDays(today),
            today,
        )
    }

    /**
     * Os apontamentos de uma pessoa no que [scope] alcança e, se pedido, só no [sector]. O setor é resolvido depois da página:
     * ela pode vir com menos linhas, ou vazia, e ainda ter a seguinte.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun reports(
        plant: PlantId,
        scope: RecordScope,
        person: String,
        range: WorkRange,
        sector: String?,
        cursor: String?,
    ): Page<PersonReport> = output.reportsOf(plant, person, range.from, range.until, cursor).map { page ->
        page.filter { scope.reaches(it.sectorId) && (sector == null || it.sectorId == sector) }
    }
}
