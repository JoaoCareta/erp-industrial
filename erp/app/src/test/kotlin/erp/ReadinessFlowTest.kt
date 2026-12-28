package erp

import com.zaxxer.hikari.HikariDataSource
import erp.shared.adapters.persistence.DatabaseProbe
import erp.shared.adapters.persistence.Migrations
import erp.shared.adapters.persistence.SchemaModule
import erp.shared.adapters.persistence.one
import erp.shared.web.DirectoryStatus
import erp.shared.web.Readiness
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration

/** A prontidão contra o banco de verdade: quantas conexões ela gasta, a migração futura que falhou e o banco fora do ar. */
@SpringBootTest
class ReadinessFlowTest @Autowired constructor(
    val db: JdbcTemplate,
    val flyway: Flyway,
    val schemas: List<SchemaModule>,
    val migrations: Migrations,
) {
    private val configured = object : DirectoryStatus {
        override val configured = true
    }

    private fun connections() = db.one("show global status like 'Connections'", { row, _ -> row.getLong("Value") })

    @Test fun askingForReadinessOpensNoConnection() {
        val readiness = Readiness(migrations, DatabaseProbe(db), configured)
        val before = connections()
        repeat(ASKED) { assertEquals(200, readiness.ready().statusCode.value()) }
        val opened = connections() - before
        assertTrue(opened < ASKED, "$ASKED pedidos abriram $opened conexões")
    }

    @Test fun withTheDatabaseDownTheAnswerIsNotReadyAndQuick() {
        val pool = HikariDataSource().apply { jdbcUrl = "jdbc:mariadb://localhost:1/erp" }
        pool.use {
            val readiness = Readiness(migrations, DatabaseProbe(JdbcTemplate(it)), configured)
            val answer = assertTimeoutPreemptively(Duration.ofSeconds(5)) { readiness.ready() }
            assertEquals(503, answer.statusCode.value())
            assertEquals(mapOf("ready" to false), answer.body)
        }
    }

    /** A volta à versão anterior depois de uma migração nova que falhou: a API sobe e fica pronta. */
    @Test fun aNewerMigrationThatFailedDoesNotHoldTheRollback() {
        val owner = schemaOwner()
        val row = """insert into flyway_history_erp(installed_rank,version,description,type,script,checksum,installed_by,execution_time,success)
            select max(installed_rank)+1,'9999','nova','SQL','V9999__nova.sql',1,'ensaio',0,0 from flyway_history_erp"""
        try {
            owner.update(row)
            val rolledBack = Migrations(flyway, schemas, SchemaModule.CLASSPATH).also { it.migrate() }
            assertEquals(migrations.history, rolledBack.history)
            assertEquals(200, Readiness(rolledBack, DatabaseProbe(db), configured).ready().statusCode.value())
        } finally {
            owner.update("delete from flyway_history_erp where version='9999'")
        }
    }

    companion object {
        private const val ASKED = 20
    }
}
