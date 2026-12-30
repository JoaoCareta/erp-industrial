package erp.production.application

import erp.access.api.PlantDirectory
import erp.production.api.StageLocator
import erp.productivity.api.OrderSheet
import erp.productivity.api.PersonReport
import erp.productivity.api.Reporter
import erp.productivity.api.StageDone
import erp.productivity.api.StageKey
import erp.productivity.api.StageOutput
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.StepTarget
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** A etapa [stepIndex] da peça [pieceIndex] de uma OS. */
data class OrderStage(val order: UUID, val pieceIndex: Int, val stepIndex: Int) {
    /** O que a etapa trabalha: o produto, quando ela é do roteiro dele ([product]), ou a peça. */
    fun target(product: Boolean): StepTarget = if (product) StepTarget.Product(stepIndex) else StepTarget.Piece(pieceIndex, stepIndex)
}

/** O nome e o setor gravados numa etapa que teve apontamento, e se ela é do roteiro do produto. */
data class RecordedStage(val name: String, val sectorId: String?, val product: Boolean)

/** Um apontamento com a ficha que a OS seguiu; [person] é o assunto do login de quem o fez e [worked], os minutos efetivos. */
data class StageOutputRow(
    val stage: OrderStage,
    val sheet: OrderSheet,
    val good: Long,
    val lost: Long,
    val person: String,
    val occurredAt: Instant,
    val worked: Long?,
    val typed: Boolean,
)

/**
 * Os apontamentos não estornados de um intervalo em UTC: o início entra, e o fim não. As leituras de um mesmo relatório
 * precisam da mesma transação.
 */
interface StageOutputRepository {
    fun output(plant: PlantId, start: LocalDateTime, end: LocalDateTime): List<StageOutputRow>

    /** Cada etapa que teve apontamento no intervalo; com [person], só dessa pessoa. */
    fun stages(plant: PlantId, start: LocalDateTime, end: LocalDateTime, person: String? = null): Map<OrderStage, RecordedStage>

    /** O nome de cada pessoa que apontou no intervalo, pelo assunto do login: o do apontamento mais recente dela. */
    fun names(plant: PlantId, start: LocalDateTime, end: LocalDateTime): Map<String, String>

    /** Uma página dos apontamentos de [person], só nas etapas [only] quando há; o setor é o gravado, ainda sem resolver. */
    fun page(
        plant: PlantId,
        person: String,
        start: LocalDateTime,
        end: LocalDateTime,
        only: Set<OrderStage>?,
        cursor: String?,
    ): Page<PersonReport>
}

/** Os apontamentos do período para a Produtividade, com o setor da etapa resolvido como no Kanban. */
@Service
class PeriodOutput(private val reports: StageOutputRepository, private val locator: StageLocator, private val directory: PlantDirectory) :
    StageOutput {
    override fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone> {
        val zone = directory.timeZone(plant)
        val (start, end) = interval(from, until, zone)
        val people = reports.names(plant, start, end).mapValues { (id, name) -> Reporter(id, name) }
        val sectors = locator.sectors(plant)
        val stages = reports.stages(plant, start, end)
        val sectorOf = stages.mapValues { (_, stage) -> sectors.resolve(stage.name, stage.sectorId) }
        return reports.output(plant, start, end).map {
            StageDone(
                StageKey(it.sheet, it.stage.target(stages.getValue(it.stage).product)),
                sectorOf[it.stage],
                it.good,
                it.lost,
                people.getValue(it.person),
                it.occurredAt.atZone(zone).toLocalDate(),
                it.worked,
                it.typed,
            )
        }
    }

    override fun reportsOf(
        plant: PlantId,
        person: String,
        from: LocalDate,
        until: LocalDate,
        cursor: String?,
        inSector: (String?) -> Boolean,
    ): Page<PersonReport> {
        val (start, end) = interval(from, until, directory.timeZone(plant))
        val sectors = locator.sectors(plant)
        val sectorOf = reports.stages(plant, start, end, person).mapValues { (_, stage) -> sectors.resolve(stage.name, stage.sectorId) }
        val shown = sectorOf.filterValues(inSector).keys
        return reports.page(plant, person, start, end, shown.takeIf { it.size < sectorOf.size }, cursor)
            .map { page -> page.map { it.copy(sectorId = sectors.resolve(it.stage, it.sectorId)) } }
    }

    private fun interval(from: LocalDate, until: LocalDate, zone: ZoneId) = from.start(zone) to until.plusDays(1).start(zone)

    /** O começo do dia da fábrica, em UTC. */
    private fun LocalDate.start(zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(atStartOfDay(zone).toInstant(), ZoneOffset.UTC)
}
