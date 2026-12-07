package erp.dashboard.domain

import erp.access.api.Permission
import erp.shared.kernel.DomainError
import erp.shared.kernel.stored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Período do painel e métricas de Gestão, sem banco. */
@Tag("unit")
class DashboardRulesTest {
    private val day = LocalDate.parse("2026-11-02")

    @Test fun shiftPeriodUsesThePlantCalendarOrALegacyOffset() {
        val saoPaulo = ShiftPeriod.of(day, day, null) { ZoneId.of("America/Sao_Paulo") }
        assertEquals(LocalDateTime.parse("2026-11-02T03:00"), saoPaulo.start)
        assertEquals(LocalDateTime.parse("2026-11-03T03:00"), saoPaulo.end)
        assertEquals("2026-11-02T00:30-03:00", saoPaulo.local(LocalDateTime.parse("2026-11-02T03:30")))
        assertEquals(LocalDateTime.parse("2026-11-02T01:00"), ShiftPeriod.of(day, day, -60) { error("calendário não usado") }.start)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, 1081) { ZoneId.of("UTC") } }
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, -1081) { ZoneId.of("UTC") } }
        for (limit in listOf(1080, -1080)) assertEquals(day, ShiftPeriod.of(day, day, limit) { error("calendário não usado") }.from)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.minusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals(Permission.SALES_OPEN, ManagementMetric.parse("sales")?.readAction)
        assertEquals(listOf(Permission.DASHBOARD_PRICES, Permission.DASHBOARD_COSTS), ManagementMetric.entries.map { it.dashboardField })
        assertNull(ManagementMetric.parse("stock"))
        assertEquals(listOf("sales", "outsourcing"), ManagementMetric.entries.map { it.toString() })
        assertEquals(listOf("order", "stage", "finished", "sale", "purchase"), ShiftEventKind.entries.map { it.toString() })
        assertEquals(ShiftEventKind.STAGE, stored<ShiftEventKind>(ShiftEventKind.STAGE.key))
    }

    /** Caracterização (Fase 0): o servidor recusa o período do painel acima de 1 ano, como a tela. */
    @Test fun shiftPeriodLastsAtMostOneYear() {
        assertEquals(day.plusYears(1), ShiftPeriod.of(day, day.plusYears(1), null) { ZoneId.of("UTC") }.until)
        val error = assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.plusYears(1).plusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals("O período máximo é de 1 ano", error.message)
    }

    /** Volta ao 10/10, 4.8: a métrica gerencial exige o campo financeiro do Painel só da conta com política gerenciada. */
    @Test fun onlyAManagedAccountNeedsTheDashboardField() {
        assertEquals(Permission.DASHBOARD_PRICES, ManagementMetric.SALES.requiredField(managed = true))
        assertEquals(Permission.DASHBOARD_COSTS, ManagementMetric.OUTSOURCING.requiredField(managed = true))
        assertNull(ManagementMetric.SALES.requiredField(managed = false))
    }
}
