package erp.dashboard.application

import erp.shared.kernel.DomainError
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

const val REPORT_SLOTS = 3
private const val REPORT_WAIT_SECONDS = 10L

/**
 * Leituras do Painel em no máximo [REPORT_SLOTS] conexões ao mesmo tempo: o restante do pool fica sempre livre para a
 * operação. A vaga vem antes da transação, então quem espera não segura conexão; quem não consegue vaga em
 * [REPORT_WAIT_SECONDS] s recebe 503 e tenta de novo. Cada leitura é uma transação só, com as consultas no mesmo retrato.
 */
@Component
class ReportGate(transactions: PlatformTransactionManager, slots: Int = REPORT_SLOTS, private val waitSeconds: Long = REPORT_WAIT_SECONDS) {
    private val slots = Semaphore(slots, true)
    private val reading = TransactionTemplate(transactions).apply {
        isReadOnly = true
        isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
    }

    fun <T> read(query: () -> T): T {
        if (!slots.tryAcquire(waitSeconds, TimeUnit.SECONDS)) throw DomainError.Unavailable("Painel ocupado; tente de novo em instantes")
        try {
            return reading.execute { query() }
        } finally {
            slots.release()
        }
    }
}
