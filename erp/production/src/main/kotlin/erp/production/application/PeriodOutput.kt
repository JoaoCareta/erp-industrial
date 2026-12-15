package erp.production.application

import erp.access.api.PlantDirectory
import erp.production.api.StageLocator
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.api.StageOutput
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** O que foi apontado numa etapa de uma OS, com o nome e o setor gravados nela. */
data class StageOutputRow(val stage: StageKey, val name: String, val sectorId: String?, val good: Long, val lost: Long)

/** Os apontamentos não estornados de um intervalo em UTC: o início entra, e o fim não. */
interface StageOutputRepository {
    fun output(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<StageOutputRow>

    /** O início de cada quarto de hora com apontamento, uma vez. Qualquer fuso começa o dia num deles. */
    fun activeQuarters(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<LocalDateTime>
}

/** Os apontamentos do período para a Produtividade, com o setor da etapa resolvido como no Kanban. */
@Service
class PeriodOutput(private val reports: StageOutputRepository, private val locator: StageLocator, private val directory: PlantDirectory) :
    StageOutput {
    override fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone> {
        val zone = directory.timeZone(plant)
        val sectors = locator.sectors(plant)
        return reports.output(plant, from.start(zone), until.plusDays(1).start(zone)).map {
            StageDone(it.stage, sectors.resolve(it.name, it.sectorId), it.good, it.lost)
        }
    }

    override fun activeDays(plant: PlantId, from: LocalDate, until: LocalDate): Set<LocalDate> {
        val zone = directory.timeZone(plant)
        return reports.activeQuarters(plant, from.start(zone), until.plusDays(1).start(zone))
            .map { it.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate() }.toSet()
    }

    /** O começo do dia da fábrica, em UTC. */
    private fun LocalDate.start(zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(atStartOfDay(zone).toInstant(), ZoneOffset.UTC)
}
