package erp

import erp.dashboard.adapters.persistence.REPORT_SLOTS
import erp.dashboard.adapters.persistence.ReportGate
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** P5.4: o Painel ocupa no máximo [REPORT_SLOTS] conexões; quem não acha vaga recebe 503 em vez de tomar o pool. */
@Tag("unit")
class ReportGateTest {
    @Test fun reportsBeyondTheSlotsWaitAndThenGiveUp() {
        val gate = ReportGate(1, 0)
        val inner = gate.run { assertThrows<DomainError.Unavailable> { gate.run { "segundo" } } }
        assertEquals("Painel ocupado; tente de novo em instantes", inner.message)
        assertEquals("liberado", gate.run { "liberado" })
        assertEquals(3, REPORT_SLOTS)
    }
}
