package erp

import erp.dashboard.adapters.persistence.REPORT_SLOTS
import erp.dashboard.adapters.persistence.ReportGate
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/** P5.3: toda conexão da API para qualquer consulta em 30 s. */
@SpringBootTest
class QueryLimitsTest @Autowired constructor(val db: JdbcTemplate) {
    @Test fun everyConnectionStopsAQueryAfterThirtySeconds() {
        assertEquals(30.0, db.queryForObject("select @@session.max_statement_time", Double::class.java))
        assertEquals(
            10.0,
            db.queryForObject("set statement max_statement_time=10 for select @@session.max_statement_time", Double::class.java),
        )
    }
}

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
