package erp.dashboard.application

import erp.access.api.PlantDirectory
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.ShiftPeriod
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningQueries
import erp.planning.api.PlanningWeek
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantChanged
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensure
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

data class ShiftEvent(
    val kind: String,
    val sourceId: UUID,
    val orderId: UUID?,
    val label: String,
    val date: String,
    val quantity: String,
    val unit: String,
    val recordId: UUID,
)

/** Linha do modelo de leitura `shift_event`, mantido pelo Painel sobre os lançamentos dos outros módulos. */
data class ShiftEventRow(
    val kind: String,
    val sourceId: UUID,
    val orderId: UUID?,
    val label: String,
    val commercialDate: LocalDate?,
    val occurredAt: LocalDateTime,
    val quantity: BigDecimal,
    val unit: String,
    val recordId: UUID,
)

data class ManagementEntry(
    val id: UUID,
    val sourceId: UUID,
    val dispatchId: UUID?,
    val kind: String,
    val date: LocalDate,
    val label: String,
    val quantity: Int,
    val unitPrice: String,
    val amount: String,
)

data class ManagementPeriod(val total: String, val entries: List<ManagementEntry>)

data class CurrentRows<T>(val asOf: Instant, val rows: List<T>)

interface ShiftEventLog {
    /** Eventos cuja leitura está entre as [actions] concedidas, do mais recente para o mais antigo. */
    fun events(plant: String, actions: Set<String>, period: ShiftPeriod): List<ShiftEventRow>
}

fun interface ManagementLedger {
    fun postings(plant: String, metric: ManagementMetric, from: LocalDate, until: LocalDate): List<ManagementEntry>
}

/** Avisa os clientes do Painel que a fábrica mudou. */
fun interface ChangeNotifier {
    fun changed(plant: PlantId)
}

@Service
class ShiftQuery(private val log: ShiftEventLog, private val directory: PlantDirectory) {
    /** Cada evento só aparece para quem tem a leitura do módulo que o originou, na fábrica inteira. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun events(actor: Actor, plant: PlantId, from: LocalDate, until: LocalDate, offset: Int?): List<ShiftEvent> {
        val period = ShiftPeriod.of(from, until, offset) { directory.timeZone(plant) }
        val actions = directory.plantActions(actor, plant)
        return log.events(plant.value, actions, period).map {
            ShiftEvent(
                it.kind,
                it.sourceId,
                it.orderId,
                it.label,
                it.commercialDate?.toString() ?: period.local(it.occurredAt),
                it.quantity.stripTrailingZeros().toPlainString(),
                it.unit,
                it.recordId,
            )
        }
    }
}

@Service
class ManagementQuery(private val ledger: ManagementLedger) {
    /** O total e o extrato vêm das mesmas linhas, nas datas de negócio da fábrica. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun period(plant: String, metric: ManagementMetric, from: LocalDate, until: LocalDate): ManagementPeriod {
        ensure(from <= until) { "Confira o período" }
        val rows = ledger.postings(plant, metric, from, until)
        return ManagementPeriod(rows.sumOf { it.amount.toBigDecimal() }.setScale(2).toPlainString(), rows)
    }
}

/** Situação atual da fábrica, composta pelas leituras publicadas de Planejamento, Produção e Terceirização. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class CurrentSituation(
    private val planning: PlanningQueries,
    private val stages: StageTotals,
    private val outsourcing: PendingServices,
    private val clock: Clock,
) {
    fun materials(group: GroupId, plant: String): PlanningWeek {
        val week = planning.week(group, plant)
        return week.copy(rows = week.rows.filter { it.reorder })
    }

    fun stages(plant: String): CurrentRows<StageTotal> = CurrentRows(clock.instant(), stages.rows(plant))

    fun assembly(group: GroupId, plant: String): CurrentRows<AssemblyOption> = CurrentRows(clock.instant(), planning.assembly(group, plant))

    fun outsourcing(plant: String): CurrentRows<ServiceGroup> = CurrentRows(clock.instant(), outsourcing.groups(plant))
}

/** Transforma os fatos dos outros módulos em avisos ao Painel, somente depois do commit. */
@Component
class PlantChangeRelay(private val notifier: ChangeNotifier, private val directory: PlantDirectory) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: PlantChanged) = notifier.changed(event.plant)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: CatalogChanged) = directory.plants(event.group).forEach(notifier::changed)
}
