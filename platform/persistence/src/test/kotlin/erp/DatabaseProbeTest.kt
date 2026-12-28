package erp

import erp.shared.adapters.persistence.DatabaseProbe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.AbstractDataSource
import java.sql.Connection
import java.sql.SQLException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** A prova do banco na prontidão: quem pergunta não espera o pool, e muitas perguntas ocupam uma conexão só. */
@Tag("unit")
class DatabaseProbeTest {
    private val asked = AtomicInteger()

    private fun probe(connect: () -> Connection) = DatabaseProbe(
        JdbcTemplate(
            object : AbstractDataSource() {
                override fun getConnection(): Connection {
                    asked.incrementAndGet()
                    return connect()
                }

                override fun getConnection(username: String, password: String) = connection
            },
        ),
    )

    @Test fun aPoolWithoutConnectionsAnswersNoWithoutWaitingForIt() {
        val never = CountDownLatch(1)
        val probe = probe {
            never.await()
            throw SQLException("solta no fim do teste")
        }
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(8)) { repeat(2) { assertFalse(probe.answers()) } }
            assertEquals(1, asked.get(), "a segunda pergunta espera a primeira, sem pedir outra conexão")
        } finally {
            never.countDown()
        }
    }

    @Test fun aRefusedConnectionAnswersNoAndTheNextQuestionTriesAgain() {
        val probe = probe { throw SQLException("fora do ar") }
        repeat(2) { assertFalse(probe.answers()) }
        assertEquals(2, asked.get())
    }
}
