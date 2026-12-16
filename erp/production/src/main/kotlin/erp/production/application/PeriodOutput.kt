package erp.production.application

import erp.access.api.PlantDirectory
import erp.production.api.StageLocator
import erp.production.api.StageRef
import erp.productivity.api.OrderSheet
import erp.productivity.api.Reporter
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.api.StageOutput
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** A etapa [stepIndex] da peça [pieceIndex] de uma OS. */
data class OrderStage(val order: UUID, val pieceIndex: Int, val stepIndex: Int)

/** Um apontamento com a ficha que a OS seguiu; [person] é o assunto do login de quem o fez. */
data class StageOutputRow(
    val stage: OrderStage,
    val sheet: OrderSheet,
    val good: Long,
    val lost: Long,
    val person: String,
    val occurredAt: Instant,
)

/**
 * Os apontamentos não estornados de um intervalo em UTC: o início entra, e o fim não. As leituras de um mesmo relatório
 * precisam da mesma transação.
 */
interface StageOutputRepository {
    fun output(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<StageOutputRow>

    /** O nome e o setor gravados em cada etapa que teve apontamento no intervalo. */
    fun stages(plant: PlantId, start: LocalDateTime, end: LocalDateTime): Map<OrderStage, StageRef>

    /** O nome de cada pessoa que apontou no intervalo, pelo assunto do login: o do apontamento mais recente dela. */
    fun names(plant: PlantId, start: LocalDateTime, end: LocalDateTime): Map<String, String>
}

/** Os apontamentos do período para a Produtividade, com o setor da etapa resolvido como no Kanban. */
@Service
class PeriodOutput(private val reports: StageOutputRepository, private val locator: StageLocator, private val directory: PlantDirectory) :
    StageOutput {
    override fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone> {
        val zone = directory.timeZone(plant)
        val (start, end) = from.start(zone) to until.plusDays(1).start(zone)
        val people = reports.names(plant, start, end).mapValues { (id, name) -> Reporter(id, name) }
        val sectors = locator.sectors(plant)
        val sectorOf = reports.stages(plant, start, end).mapValues { (_, stage) -> sectors.resolve(stage.name, stage.sectorId) }
        return reports.output(plant, start, end).map {
            StageDone(
                StageKey(it.sheet, it.stage.pieceIndex, it.stage.stepIndex),
                sectorOf[it.stage],
                it.good,
                it.lost,
                people.getValue(it.person),
                it.occurredAt.atZone(zone).toLocalDate(),
            )
        }
    }

    /** O começo do dia da fábrica, em UTC. */
    private fun LocalDate.start(zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(atStartOfDay(zone).toInstant(), ZoneOffset.UTC)
}
