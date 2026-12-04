package erp

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/**
 * Ensaio de upgrade.ps1: o banco nasce com a collation padrão do servidor de produção (utf8mb4_uca1400_ai_ci) e
 * recebe todas as migrações. Sem o beforeMigrate a V49 criava item_photo nessa collation e a V68 parava com errno 150.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ERP_SERVER_DEFAULT_COLLATION", matches = "check")
class ServerCollationTest @Autowired constructor(val db: JdbcTemplate, val flyway: Flyway) {
    @Test
    fun migratesADatabaseCreatedWithTheServerDefaultCollation() {
        val info = flyway.info()
        assertEquals(info.all().mapNotNull { it.version }.max(), info.current().version)
        val odd = db.queryForList(
            "select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE' " +
                "and table_name <> 'flyway_schema_history' and table_collation <> 'utf8mb4_nopad_bin'",
            String::class.java,
        )
        assertEquals(emptyList<String>(), odd)
    }
}
