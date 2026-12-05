package erp

import erp.shared.adapters.persistence.Migrations
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/**
 * Ensaio de upgrade.ps1: o banco nasce com a collation padrão do servidor de produção (utf8mb4_uca1400_ai_ci) e
 * recebe todas as migrações. Sem o callback de collation (db/callback), uma tabela criada sem collation explícita nasce
 * nessa collation e uma FK para ela falha com errno 150 (foi o que aconteceu com item_photo no legado).
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ERP_SERVER_DEFAULT_COLLATION", matches = "check")
class ServerCollationTest @Autowired constructor(val db: JdbcTemplate, val migrations: Migrations) {
    @Test
    fun migratesADatabaseCreatedWithTheServerDefaultCollation() {
        for (module in migrations.modules) {
            val info = module.info()
            assertEquals(info.all().mapNotNull { it.version }.max(), info.current().version)
        }
        val odd = db.queryForList(
            "select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE' " +
                "and table_name not like 'flyway\\_%' and table_collation <> 'utf8mb4_nopad_bin'",
            String::class.java,
        )
        assertEquals(emptyList<String>(), odd)
    }
}
