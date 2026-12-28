package erp

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import erp.shared.adapters.persistence.NestedPool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource

/** ADR 0031: os dois pools nascem da mesma configuração, só o tamanho muda, e fecham juntos. */
@Tag("unit")
class NestedPoolSettingsTest {
    @Test fun bothPoolsShareTheSettingsAndCloseTogether() {
        val settings = HikariConfig().apply {
            maximumPoolSize = 10
            transactionIsolation = "TRANSACTION_READ_COMMITTED"
            connectionInitSql = "set session max_statement_time=30"
        }
        val source = NestedPool().dataSource(settings) as AbstractRoutingDataSource
        source.afterPropertiesSet()
        val pools = (source.resolvedDataSources.values + source.resolvedDefaultDataSource).map { it as HikariDataSource }
        assertEquals(listOf(2, 10), pools.map { it.maximumPoolSize })
        assertEquals(setOf("TRANSACTION_READ_COMMITTED"), pools.map { it.transactionIsolation }.toSet())
        assertEquals(setOf("set session max_statement_time=30"), pools.map { it.connectionInitSql }.toSet())
        (source as AutoCloseable).close()
        assertTrue(pools.all { it.isClosed })
    }
}
