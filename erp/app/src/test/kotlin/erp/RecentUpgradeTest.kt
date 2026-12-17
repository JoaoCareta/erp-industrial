package erp

import erp.access.domain.PermissionCatalog
import erp.production.application.ExecutionService
import erp.shared.adapters.persistence.Migrations
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.application.MaterialLedgerService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.io.File

/**
 * Ensaio de upgrade.ps1: `install` cria o banco com as migrações da versão em produção e anota quantos registros há
 * em cada tabela; `check` sobe a versão atual sobre o mesmo banco (ou, no corte do ADR 0011, sobre o banco novo para
 * onde os dados foram copiados) e confere esquema, registros e leituras. Os históricos do Flyway ficam fora da contagem.
 * Nas tabelas de direitos só contam as chaves do catálogo: a chave que sai dele sai também do banco, numa correção de
 * dados própria (ADR 0011, M6), e as demais linhas não podem mudar. A chave que entra no catálogo copiada de outra por uma
 * correção de dados ([COPIED]) fica fora da contagem: a cópia é linha nova, e as linhas de antes não mudam.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "install|check")
class RecentUpgradeTest @Autowired constructor(
    val db: JdbcTemplate,
    val migrations: Migrations,
    val execution: ExecutionService,
    val ledger: MaterialLedgerService,
) {
    private val file = File(System.getenv("ERP_RECENT_COUNTS"))

    private fun counts(): Map<String, Long> = db.queryForList(
        "select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE' " +
            "and table_name not like 'flyway\\_%'",
        String::class.java,
    ).filterNotNull().associateWith { table ->
        if (table in RIGHTS) {
            db.queryForList("select permission_key from `$table`", String::class.java)
                .count { it in PermissionCatalog.keys && it !in COPIED }.toLong()
        } else {
            db.one("select count(*) from `$table`", Long::class.java)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "install")
    fun recordsTheRecentInstallation() {
        val counts = counts()
        assertTrue(counts.values.sum() > 0, "A instalação recente precisa de registros para o ensaio")
        file.writeText(counts.entries.joinToString("\n") { (table, rows) -> "$table=$rows" })
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun migratesTheRecentInstallationToTheCurrentSchema() {
        for (module in migrations.modules) {
            val info = module.info()
            assertEquals(emptyList<String>(), info.pending().map { it.script })
            assertEquals(info.all().mapNotNull { it.version }.max(), info.current().version)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun keepsEveryRecordOfTheRecentInstallation() {
        val before = file.readLines().associate { line -> line.substringBefore('=') to line.substringAfter('=').toLong() }
        val after = counts()
        assertEquals(before, before.mapValues { (table, _) -> after[table] })
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_RECENT_UPGRADE", matches = "check")
    fun readsEveryPlantAfterTheUpgrade() {
        val plants = db.queryForList("select id, group_id from plant")
        assertTrue(plants.isNotEmpty())
        for (plant in plants) {
            val id = plant["id"] as String
            execution.board(PlantId(id), Actor("ensaio", "leitura"))
            ledger.list(GroupId(plant["group_id"] as String), PlantId(id))
        }
    }

    private companion object {
        /** Tabelas que guardam chaves de permissão. */
        val RIGHTS = setOf("person_rule", "access_team_right", "access_profile_right")

        /** Chaves que uma correção de dados copia de outra: `board.reverse` de `orders.correct` (V9, dia na fábrica, A1-10). */
        val COPIED = setOf("board.reverse")
    }
}
