package erp

import erp.dashboard.application.REPORT_SLOTS
import erp.dashboard.application.ReportGate
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus

/**
 * P5.4: o Painel ocupa no máximo [REPORT_SLOTS] conexões; quem não acha vaga recebe 503 em vez de tomar o pool. A vaga vem
 * antes da transação: quem espera ainda não abriu conexão.
 */
@Tag("unit")
class ReportGateTest {
    private val opened = mutableListOf<TransactionDefinition>()
    private val transactions = object : AbstractPlatformTransactionManager() {
        override fun doGetTransaction() = Any()

        override fun doBegin(transaction: Any, definition: TransactionDefinition) {
            opened += definition
        }

        override fun doCommit(status: DefaultTransactionStatus) = Unit

        override fun doRollback(status: DefaultTransactionStatus) = Unit
    }

    @Test fun reportsBeyondTheSlotsWaitAndThenGiveUp() {
        val gate = ReportGate(transactions, 1, 0)
        val inner = gate.read { assertThrows<DomainError.Unavailable> { gate.read { "segundo" } } }
        assertEquals("Painel ocupado; tente de novo em instantes", inner.message)
        assertEquals("liberado", gate.read { "liberado" })
        assertEquals(3, REPORT_SLOTS)
    }

    @Test fun whoWaitsForASlotHoldsNoConnection() {
        val gate = ReportGate(transactions, 1, 0)
        gate.read { assertThrows<DomainError.Unavailable> { gate.read { "segundo" } } }
        assertEquals(1, opened.size)
        assertEquals(true, opened.single().isReadOnly)
        assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, opened.single().isolationLevel)
    }
}
