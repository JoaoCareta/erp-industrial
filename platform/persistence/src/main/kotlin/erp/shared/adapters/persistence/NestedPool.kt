package erp.shared.adapters.persistence

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource
import org.springframework.jdbc.support.JdbcTransactionManager
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator
import org.springframework.jdbc.support.SQLExceptionTranslator
import javax.sql.DataSource

/** Ligada na thread enquanto a transação de fora está suspensa: a que corre é a de dentro (`REQUIRES_NEW`). */
private val nested = ThreadLocal.withInitial { false }

/** `ER_CHECKREAD`: outra transação mudou a linha depois do retrato desta. */
private const val RECORD_CHANGED = 1020

/**
 * ADR 0031: a transação de dentro usa um pool só dela. Quem espera por ela segura uma conexão do pool principal; se as duas
 * saíssem do mesmo pool, tantas negativas simultâneas quantas conexões ele tem esperariam umas pelas outras até o limite do
 * pool. Os dois pools têm a mesma configuração (`spring.datasource.hikari.*`) e só o tamanho muda.
 */
@Configuration
class NestedPool {
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    fun poolSettings(properties: DataSourceProperties) = HikariConfig().apply {
        jdbcUrl = properties.determineUrl()
        username = properties.determineUsername()
        password = properties.determinePassword()
    }

    @Bean
    fun dataSource(poolSettings: HikariConfig): DataSource = PoolByTransaction(poolSettings)

    @Bean
    fun transactionManager(dataSource: DataSource) = SuspensionMarker(dataSource)

    /**
     * Traduz a falha do banco pelo código do MariaDB: a espera de trava esgotada (1205) chega com o SQLSTATE genérico `HY000`,
     * e só o código diz que é uma falha de trava (`PessimisticLockingFailureException`, ADR 0010). O `JdbcTemplate` o usa. A
     * lista do Spring não tem o [RECORD_CHANGED]: ele entra pela tradução própria, e os outros códigos seguem os da lista.
     */
    @Bean
    fun sqlExceptionTranslator(): SQLExceptionTranslator = SQLErrorCodeSQLExceptionTranslator("MariaDB").apply {
        customTranslator = SQLExceptionTranslator { task, sql, failure ->
            if (failure.errorCode != RECORD_CHANGED) return@SQLExceptionTranslator null
            PessimisticLockingFailureException("$task; SQL [$sql]; ${failure.message}", failure)
        }
    }
}

/** O pool principal ou, com uma transação suspensa na thread, o da transação de dentro. Fecha os dois. */
private class PoolByTransaction(settings: HikariConfig) :
    AbstractRoutingDataSource(),
    AutoCloseable {
    private val main = HikariDataSource().also(settings::copyStateTo)
    private val inner = HikariDataSource().also(settings::copyStateTo).apply {
        poolName = "nested"
        maximumPoolSize = NESTED_POOL
    }

    init {
        setDefaultTargetDataSource(main)
        setTargetDataSources(mapOf(true to inner))
    }

    override fun determineCurrentLookupKey(): Any = nested.get()

    override fun close() = main.use { inner.close() }

    private companion object {
        /** Cada transação de dentro é curta (uma auditoria, uma reserva) e nunca espera outra: duas dão vazão. */
        const val NESTED_POOL = 2
    }
}

/**
 * Marca a thread enquanto há uma transação suspensa. A de dentro nunca abre outra: a terceira sairia do mesmo pool que a
 * segunda, e a espera em círculo voltaria.
 */
class SuspensionMarker(dataSource: DataSource) : JdbcTransactionManager(dataSource) {
    override fun doSuspend(transaction: Any): Any {
        check(!nested.get()) { "A transação de dentro não abre outra transação (ADR 0031)" }
        return super.doSuspend(transaction).also { nested.set(true) }
    }

    override fun doResume(transaction: Any?, suspendedResources: Any) {
        nested.remove()
        super.doResume(transaction, suspendedResources)
    }
}
