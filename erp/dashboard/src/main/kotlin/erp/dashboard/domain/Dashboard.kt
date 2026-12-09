package erp.dashboard.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.StageSectors
import erp.production.api.StageTotal
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Keyed
import erp.shared.kernel.browserOffset
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Período do turno em datas da fábrica. Lançamentos com data de negócio (vendas, compras) usam a data; os demais usam o
 * instante, convertido do calendário da fábrica para UTC. Clientes anteriores ainda informam um deslocamento explícito em minutos.
 */
data class ShiftPeriod(val from: LocalDate, val until: LocalDate, val zone: ZoneId) {
    init {
        BusinessDate.ordered(from, until)
    }

    val start: LocalDateTime get() = utc(from)
    val end: LocalDateTime get() = utc(until.plusDays(1))

    private fun utc(day: LocalDate) = day.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()

    /** Instante gravado em UTC, apresentado no calendário do período. */
    fun local(occurredAt: LocalDateTime): String = occurredAt.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime().toString()

    companion object {
        fun of(from: LocalDate, until: LocalDate, offset: Int?, calendar: () -> ZoneId): ShiftPeriod {
            val zone = browserOffset(offset) { "Confira o deslocamento do fuso" }
            BusinessDate.period(from, until)
            return ShiftPeriod(from, until, zone ?: calendar())
        }
    }
}

/** Métricas gerenciais; cada uma exige também a leitura do seu módulo e, em política gerenciada, o campo financeiro do Painel. */
enum class ManagementMetric(override val key: String, val readAction: Permission, val dashboardField: Permission) : Keyed {
    SALES("sales", Permission.SALES_OPEN, Permission.DASHBOARD_PRICES),
    OUTSOURCING("outsourcing", Permission.OUTSOURCING_OPEN, Permission.DASHBOARD_COSTS),
    ;

    override fun toString() = key

    /** O campo financeiro do Painel que a métrica exige, só da conta com política gerenciada; a legada vê todos. */
    fun requiredField(managed: Boolean): Permission? = dashboardField.takeIf { managed }

    companion object {
        fun parse(text: String): ManagementMetric = ensureNotNull(keyed<ManagementMetric>(text)) { "Métrica gerencial desconhecida" }
    }
}

/** Tipo de evento do turno, gravado na visão `shift_event` pelo módulo que originou o lançamento. */
enum class ShiftEventKind(override val key: String) : Keyed {
    ORDER("order"),
    STAGE("stage"),
    FINISHED("finished"),
    SALE("sale"),
    PURCHASE("purchase"),
    ;

    override fun toString() = key

    /** O evento aparece no turno: o apontamento de etapa só no [sector] que o Kanban ([board]) e o Painel alcançam. */
    fun shownAt(sector: String?, dashboard: RecordScope, board: RecordScope) =
        this != STAGE || (board.reaches(sector) && dashboard.reaches(sector))
}

/**
 * Tipos de evento do turno que a conta gerenciada vê: OS e concluídos com o Painel e as OS na fábrica inteira; etapas com
 * o Kanban em algum setor; vendas com o Painel e Vendas inteiros; compras com o preço do Painel e Compras inteiras.
 */
fun visibleKinds(
    dashboard: RecordScope,
    board: RecordScope,
    orders: RecordScope,
    sales: RecordScope,
    purchases: RecordScope,
): Set<ShiftEventKind> = buildSet {
    if (dashboard.unrestricted && orders.unrestricted) addAll(listOf(ShiftEventKind.ORDER, ShiftEventKind.FINISHED))
    if (board.granted) add(ShiftEventKind.STAGE)
    if (dashboard.unrestricted && sales.unrestricted) add(ShiftEventKind.SALE)
    if (dashboard.allowsField(Permission.DASHBOARD_PRICES) && purchases.unrestricted) add(ShiftEventKind.PURCHASE)
}

/** O Painel ([panel]) e o Kanban ([source]) valem na fábrica inteira: a leitura dispensa o recorte por setor. */
fun reachesWholePlant(panel: RecordScope, source: RecordScope) = panel.unrestricted && source.unrestricted

/**
 * A coluna do Kanban no Painel, só com os cartões cujo setor (o gravado na etapa do cartão) está nos dois escopos; aparece
 * se algum cartão passa ou, vazia, pelo setor do nome da etapa. A de concluídos (sem etapa) nunca aparece.
 */
fun StageSectors.visibleColumn(column: StageTotal, panel: RecordScope, source: RecordScope): StageTotal? {
    val stage = column.stage ?: return null
    fun reached(sector: String?) = permits(stage, sector, panel) && permits(stage, sector, source)
    val cards = column.cards.filter { reached(it.sectorId) }
    return column.copy(cards = cards).takeIf { cards.isNotEmpty() || (column.cards.isEmpty() && reached(null)) }
}

private fun StageSectors.permits(stage: String, sectorId: String?, scope: RecordScope) =
    scope.unrestricted || allows(stage, sectorId) { scope.allows(it) }
