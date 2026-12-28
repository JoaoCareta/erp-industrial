package erp.shared.adapters.persistence

import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.sql.Connection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Se o banco responde agora, por uma conexão do pool da API. Quem pergunta espera até [WAIT_SECONDS], e não os 30 s que o
 * pool espera por uma conexão. Só há uma pergunta em curso: quem chega no meio espera a mesma, para a rota pública de
 * prontidão não ocupar mais de uma conexão, nem com o banco fora do ar.
 */
@Component
class DatabaseProbe(private val db: JdbcTemplate) {
    private val log = LoggerFactory.getLogger(javaClass)
    private var asking = CompletableFuture.completedFuture(false)

    fun answers(): Boolean = current().copy().completeOnTimeout(false, WAIT_SECONDS, TimeUnit.SECONDS).join()

    @Synchronized
    private fun current(): CompletableFuture<Boolean> {
        if (asking.isDone) asking = CompletableFuture.supplyAsync(::ask) { Thread.startVirtualThread(it) }.exceptionally(::down)
        return asking
    }

    private fun ask(): Boolean = db.execute(ConnectionCallback(::select))

    /** Sem o limite no soquete, uma conexão cortada no meio seguraria a pergunta, e com ela todas as seguintes. */
    private fun select(connection: Connection): Boolean {
        connection.setNetworkTimeout(Runnable::run, TimeUnit.SECONDS.toMillis(WAIT_SECONDS).toInt())
        return connection.createStatement().use { it.execute("select 1") }
    }

    private fun down(error: Throwable): Boolean {
        log.warn("O banco não respondeu à prontidão", error)
        return false
    }

    private companion object {
        const val WAIT_SECONDS = 2L
    }
}
