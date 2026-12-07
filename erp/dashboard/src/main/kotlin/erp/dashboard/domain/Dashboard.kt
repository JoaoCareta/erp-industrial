package erp.dashboard.domain

import erp.access.api.Permission
import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Keyed
import erp.shared.kernel.ensure
import erp.shared.kernel.keyed
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private const val SECONDS_PER_MINUTE = 60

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
        private const val MAX_OFFSET_MINUTES = 1080

        fun of(from: LocalDate, until: LocalDate, offset: Int?, calendar: () -> ZoneId): ShiftPeriod {
            ensure(offset == null || offset in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES) { "Confira o deslocamento do fuso" }
            BusinessDate.period(from, until)
            return ShiftPeriod(from, until, offset?.let { ZoneOffset.ofTotalSeconds(it * SECONDS_PER_MINUTE) } ?: calendar())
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
        fun parse(text: String): ManagementMetric? = keyed(text)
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
}
