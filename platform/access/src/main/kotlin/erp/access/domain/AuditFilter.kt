package erp.access.domain

import erp.shared.kernel.BusinessDate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Filtros do histórico; nulos não filtram. [person] é a conta de quem fez; o período vai de [start] até antes de [end]. */
data class AuditFilter(val person: UUID?, val start: Instant?, val end: Instant?) {
    companion object {
        /** Do começo do dia [from] ao fim do dia [until], os dois inclusive, no fuso da fábrica, lido só quando há período. */
        fun of(person: UUID?, from: LocalDate?, until: LocalDate?, zone: () -> ZoneId): AuditFilter {
            BusinessDate.ordered(from, until)
            val plantZone by lazy(zone)
            fun startOf(day: LocalDate) = day.atStartOfDay(plantZone).toInstant()
            return AuditFilter(person, from?.let { startOf(supported(it)) }, until?.let { startOf(supported(it).plusDays(1)) })
        }

        /** A data fora da faixa das consultas vale como o limite dela: o histórico inteiro está dentro. */
        private fun supported(day: LocalDate) = day.coerceIn(BusinessDate.FIRST, BusinessDate.LAST_QUERY)
    }
}
