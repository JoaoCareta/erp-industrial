package erp.dashboard.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.RecordScope
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.ShiftEventKind
import erp.dashboard.domain.ShiftPeriod
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.planning.api.AssemblyOption
import erp.planning.api.PlanningQueries
import erp.planning.api.PlanningWeek
import erp.production.api.StageLocator
import erp.production.api.StageTotal
import erp.production.api.StageTotals
import erp.shared.kernel.Actor
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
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
    val kind: ShiftEventKind,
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
    val kind: ShiftEventKind,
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
    val unitPrice: Money,
    val amount: Money,
)

data class ManagementPeriod(val total: Money, val entries: List<ManagementEntry>)

data class CurrentRows<T>(val asOf: Instant, val rows: List<T>)

interface ShiftEventLog {
    /** Eventos cuja leitura está entre as [actions] concedidas, do mais recente para o mais antigo. */
    fun events(plant: PlantId, actions: Set<String>, period: ShiftPeriod): List<ShiftEventRow>

    /** Eventos dos tipos [kinds], do mais recente para o mais antigo. */
    fun eventsOfKinds(plant: PlantId, kinds: Set<ShiftEventKind>, period: ShiftPeriod): List<ShiftEventRow>
}

fun interface ManagementLedger {
    fun postings(plant: PlantId, metric: ManagementMetric, from: LocalDate, until: LocalDate): List<ManagementEntry>
}

/** Avisa os clientes do Painel que a fábrica mudou. */
fun interface ChangeNotifier {
    fun changed(plant: PlantId)
}

@Service
class ShiftQuery(
    private val log: ShiftEventLog,
    private val directory: PlantDirectory,
    private val authorizer: Authorizer,
    private val stages: StageLocator,
) {
    /**
     * Sem política gerenciada, cada evento só aparece para quem tem a leitura do módulo que o originou, na fábrica inteira.
     * Com política gerenciada, os tipos seguem os escopos do Painel e dos módulos de origem; apontamentos de etapa
     * aparecem só quando o setor da etapa está no escopo do Kanban e no do Painel.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun events(actor: Actor, plant: PlantId, from: LocalDate, until: LocalDate, offset: Int?): List<ShiftEvent> {
        val dashboard = authorizer.scope(actor, Permission.DASHBOARD_OPEN, plant)
        val managed = authorizer.managed(actor, plant)
        val period = ShiftPeriod.of(from, until, offset) { directory.timeZone(plant) }
        val rows = if (managed) {
            managedEvents(
                actor,
                plant,
                dashboard,
                period,
            )
        } else {
            log.events(plant, directory.plantActions(actor, plant), period)
        }
        return rows.map {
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

    private fun managedEvents(actor: Actor, plant: PlantId, dashboard: RecordScope, period: ShiftPeriod): List<ShiftEventRow> {
        val board = authorizer.availableScope(actor, Permission.BOARD_OPEN, plant)
        val kinds = visibleKinds(actor, plant, dashboard, board)
        if (kinds.isEmpty()) return emptyList()
        val rows = log.eventsOfKinds(plant, kinds, period)
        if (board.unrestricted && dashboard.unrestricted) return rows
        val reported = rows.filter { it.kind == ShiftEventKind.STAGE }.mapNotNull { row -> row.orderId?.let { it to row.sourceId } }
        val names = stages.reportStages(plant, reported)
        val sectors = stages.sectors(plant)
        return rows.filter { row ->
            val sector = row.orderId?.let { names[it to row.sourceId] }?.let(sectors::resolve)
            row.kind != ShiftEventKind.STAGE || (board.reaches(sector) && dashboard.reaches(sector))
        }
    }

    /** Tipos de evento que a conta gerenciada enxerga, pelos escopos do Painel e dos módulos de origem. */
    private fun visibleKinds(actor: Actor, plant: PlantId, dashboard: RecordScope, board: RecordScope): Set<ShiftEventKind> {
        val orders = authorizer.availableScope(actor, Permission.ORDERS_OPEN, plant)
        val sales = authorizer.availableScope(actor, Permission.SALES_OPEN, plant)
        val purchases = authorizer.availableScope(actor, Permission.PURCHASES_OPEN, plant)
        return buildSet {
            if (dashboard.unrestricted && orders.unrestricted) addAll(listOf(ShiftEventKind.ORDER, ShiftEventKind.FINISHED))
            if (board.granted) add(ShiftEventKind.STAGE)
            if (dashboard.unrestricted && sales.unrestricted) add(ShiftEventKind.SALE)
            if (dashboard.allowsField(Permission.DASHBOARD_PRICES) && purchases.unrestricted) add(ShiftEventKind.PURCHASE)
        }
    }

    private fun RecordScope.reaches(sector: String?) = unrestricted || (sector != null && allows(sector))
}

@Service
class ManagementQuery(private val ledger: ManagementLedger, private val authorizer: Authorizer) {
    /**
     * O total e o extrato vêm das mesmas linhas, nas datas de negócio da fábrica. A métrica exige a leitura do módulo de
     * origem e, em política gerenciada, o campo financeiro do Painel.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun period(actor: Actor, plant: PlantId, metric: ManagementMetric, from: LocalDate, until: LocalDate): ManagementPeriod {
        authorizer.require(actor, metric.readAction, plant)
        metric.requiredField(authorizer.managed(actor, plant))?.let { authorizer.require(actor, it, plant) }
        BusinessDate.ordered(from, until)
        val rows = ledger.postings(plant, metric, from, until)
        return ManagementPeriod(rows.fold(Money.ZERO) { total, row -> total + row.amount }, rows)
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
    private val authorizer: Authorizer,
    private val locator: StageLocator,
) {
    fun materials(group: GroupId, plant: PlantId): PlanningWeek {
        val week = planning.week(group, plant)
        return week.copy(rows = week.rows.filter { it.reorder })
    }

    /** Colunas do Kanban cujo setor está no escopo do Painel e no do Kanban; a coluna de concluídos exige a fábrica inteira. */
    fun stages(actor: Actor, plant: PlantId): CurrentRows<StageTotal> {
        val panel = authorizer.scope(actor, Permission.DASHBOARD_OPEN, plant)
        val source = authorizer.scope(actor, Permission.BOARD_OPEN, plant)
        val rows = stages.rows(plant)
        if (panel.unrestricted && source.unrestricted) return CurrentRows(clock.instant(), rows)
        val sectors = locator.sectors(plant)
        fun RecordScope.permits(stage: String) = unrestricted || sectors.allows(stage) { allows(it) }
        return CurrentRows(clock.instant(), rows.filter { row -> row.stage?.let { panel.permits(it) && source.permits(it) } == true })
    }

    fun assembly(group: GroupId, plant: PlantId): CurrentRows<AssemblyOption> =
        CurrentRows(clock.instant(), planning.assembly(group, plant))

    fun outsourcing(plant: PlantId): CurrentRows<ServiceGroup> = CurrentRows(clock.instant(), outsourcing.groups(plant))
}

/** Transforma os fatos dos outros módulos em avisos ao Painel, somente depois do commit. */
@Component
class PlantChangeRelay(private val notifier: ChangeNotifier, private val directory: PlantDirectory) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: PlantEvent) = notifier.changed(event.plant)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: CatalogChanged) = directory.plants(event.group).forEach(notifier::changed)
}
