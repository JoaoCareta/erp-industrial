package erp.dashboard.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.access.api.PlantDirectory
import erp.access.api.RecordScope
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.ShiftEventKind
import erp.dashboard.domain.ShiftPeriod
import erp.dashboard.domain.reachesWholePlant
import erp.dashboard.domain.visibleColumn
import erp.dashboard.domain.visibleKinds
import erp.outsourcing.api.PendingServices
import erp.outsourcing.api.ServiceGroup
import erp.planning.api.AssemblyOption
import erp.planning.api.FortnightView
import erp.planning.api.PlanningFortnight
import erp.planning.api.PlanningQueries
import erp.production.api.ProductionOrders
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
import erp.shared.kernel.Quantity
import erp.shared.kernel.plain
import erp.stock.api.NegativeStock
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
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
) {
    /** A OS e a chave do apontamento, quando o evento vem de uma OS. */
    val report: Pair<UUID, UUID>? get() = orderId?.let { it to sourceId }
}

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

/** Material com o estoque livre negativo no Painel; [orderNumber] é o da OS da baixa mais recente, quando ela existe. */
data class StockAlertRow(val materialId: UUID, val name: String, val unitCode: String, val free: Quantity, val orderNumber: Long?)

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
    private val gate: ReportGate,
) {
    /**
     * Sem política gerenciada, cada evento só aparece para quem tem a leitura do módulo que o originou, na fábrica inteira.
     * Com política gerenciada, os tipos seguem os escopos do Painel e dos módulos de origem; apontamentos de etapa
     * aparecem só quando o setor da etapa está no escopo do Kanban e no do Painel.
     */
    fun events(actor: Actor, plant: PlantId, from: LocalDate, until: LocalDate, offset: Int?): List<ShiftEvent> = gate.read {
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
        rows.map {
            ShiftEvent(
                it.kind,
                it.sourceId,
                it.orderId,
                it.label,
                it.commercialDate?.toString() ?: period.local(it.occurredAt),
                it.quantity.plain(),
                it.unit,
                it.recordId,
            )
        }
    }

    private fun managedEvents(actor: Actor, plant: PlantId, dashboard: RecordScope, period: ShiftPeriod): List<ShiftEventRow> {
        val board = scope(actor, plant, Permission.BOARD_OPEN)
        val kinds =
            visibleKinds(
                dashboard,
                board,
                scope(actor, plant, Permission.ORDERS_OPEN),
                scope(actor, plant, Permission.SALES_OPEN),
                scope(actor, plant, Permission.PURCHASES_OPEN),
            )
        if (kinds.isEmpty()) return emptyList()
        val rows = log.eventsOfKinds(plant, kinds, period)
        if (reachesWholePlant(dashboard, board)) return rows
        return bySector(plant, rows, dashboard, board)
    }

    private fun scope(actor: Actor, plant: PlantId, action: Permission) = authorizer.availableScope(actor, action, plant)

    /** Os apontamentos de etapa ficam só no setor que o Kanban e o Painel alcançam. */
    private fun bySector(plant: PlantId, rows: List<ShiftEventRow>, dashboard: RecordScope, board: RecordScope): List<ShiftEventRow> {
        val names = stages.reportStages(plant, rows.filter { it.kind == ShiftEventKind.STAGE }.mapNotNull { it.report })
        val sectors = stages.sectors(plant)
        return rows.filter { row ->
            row.kind.shownAt(row.report?.let(names::get)?.let { sectors.resolve(it.name, it.sectorId) }, dashboard, board)
        }
    }
}

@Service
class ManagementQuery(private val ledger: ManagementLedger, private val authorizer: Authorizer, private val gate: ReportGate) {
    /**
     * O total e o extrato vêm das mesmas linhas, nas datas de negócio da fábrica. A métrica exige a leitura do módulo de
     * origem e, em política gerenciada, o campo financeiro do Painel. O teto do período vem antes da fila de relatórios.
     */
    fun period(actor: Actor, plant: PlantId, metric: ManagementMetric, from: LocalDate, until: LocalDate): ManagementPeriod {
        BusinessDate.period(from, until)
        return gate.read {
            authorizer.require(actor, metric.readAction, plant)
            metric.requiredField(authorizer.managed(actor, plant))?.let { authorizer.require(actor, it, plant) }
            BusinessDate.ordered(from, until)
            val rows = ledger.postings(plant, metric, from, until)
            ManagementPeriod(rows.fold(Money.ZERO) { total, row -> total + row.amount }, rows)
        }
    }
}

/** As etapas do Kanban no Painel, recortadas pelo escopo de quem lê. */
@Service
class CurrentStages(
    private val stages: StageTotals,
    private val clock: Clock,
    private val authorizer: Authorizer,
    private val locator: StageLocator,
    private val gate: ReportGate,
) {
    /** Colunas do Kanban com os cartões cujo setor está no escopo do Painel e no do Kanban; a de concluídos exige a fábrica inteira. */
    fun stages(actor: Actor, plant: PlantId): CurrentRows<StageTotal> = gate.read {
        val panel = authorizer.scope(actor, Permission.DASHBOARD_OPEN, plant)
        val source = authorizer.scope(actor, Permission.BOARD_OPEN, plant)
        val rows = stages.rows(plant)
        val visible = if (reachesWholePlant(panel, source)) {
            rows
        } else {
            val sectors = locator.sectors(plant)
            rows.mapNotNull { sectors.visibleColumn(it, panel, source) }
        }
        CurrentRows(clock.instant(), visible)
    }
}

/** Situação atual da fábrica, composta pelas leituras publicadas de Planejamento, Estoque e Terceirização. */
@Service
class CurrentSituation(
    private val planning: PlanningQueries,
    private val outsourcing: PendingServices,
    private val negativeStock: NegativeStock,
    private val orders: ProductionOrders,
    private val clock: Clock,
    private val gate: ReportGate,
    private val fortnights: PlanningFortnight,
) {
    /** A quinzena do Planejamento: a transação de leitura dele entra na que o [ReportGate] abre. */
    fun fortnight(group: GroupId, plant: PlantId): FortnightView = gate.read { fortnights.fortnight(group, plant) }

    fun assembly(group: GroupId, plant: PlantId): CurrentRows<AssemblyOption> =
        gate.read { CurrentRows(clock.instant(), planning.assembly(group, plant)) }

    fun outsourcing(plant: PlantId): CurrentRows<ServiceGroup> = gate.read { CurrentRows(clock.instant(), outsourcing.groups(plant)) }

    /** Materiais com o livre negativo; o alerta some sozinho quando a entrada devolve o livre a zero ou mais. */
    fun stockAlerts(plant: PlantId): CurrentRows<StockAlertRow> = gate.read {
        val alerts = negativeStock.alerts(plant)
        val numbers = orders.numbers(plant, alerts.mapNotNullTo(mutableSetOf()) { it.orderId })
        CurrentRows(
            clock.instant(),
            alerts.map { StockAlertRow(it.materialId, it.name, it.unitCode, it.free, it.orderId?.let(numbers::get)) },
        )
    }
}

/** Transforma os fatos dos outros módulos em avisos ao Painel, somente depois do commit. */
@Component
class PlantChangeRelay(private val notifier: ChangeNotifier, private val directory: PlantDirectory) {
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: PlantEvent) = notifier.changed(event.plant)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: CatalogChanged) = directory.plants(event.group).forEach(notifier::changed)
}
