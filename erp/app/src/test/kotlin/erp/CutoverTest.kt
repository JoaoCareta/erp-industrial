package erp

import erp.access.adapters.persistence.PlatformSchema
import erp.shared.adapters.persistence.SchemaModule
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File

/**
 * Passos do corte do ADR 0011 que o Spring não faz, num banco dado por `DB_URL` com a conta de migração:
 * - `legacy`: instala as migrações antigas de `ERP_LEGACY_LOCATIONS` no histórico antigo e anota em
 *   `ERP_RECENT_COUNTS` quantos registros há em cada tabela (o formato que o RecentUpgradeTest confere);
 * - `schema`: aplica as baselines de platform e erp até as visões (V2), o destino que scripts/cutover.py carrega;
 * - `triggers`: completa as baselines (os gatilhos entram depois da carga).
 * A API não serve para isso: diante do banco antigo ela recusa subir, que é o que o corte quer em produção.
 * Sem Spring, mas com banco: a tag o mantém fora das suítes unitária e de mutação.
 */
@Tag("cutover")
@EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "legacy|schema|triggers")
class CutoverTest {
    private fun env(name: String) = checkNotNull(System.getenv(name)) { "Defina $name" }

    private val base = Flyway.configure()
        .dataSource(
            env("DB_URL"),
            System.getenv("DB_MIGRATE_USER") ?: env("DB_USER"),
            System.getenv("DB_MIGRATE_PASSWORD") ?: env("DB_PASSWORD"),
        )
        .placeholders(mapOf("issuer" to env("OIDC_ISSUER"), "jwks" to env("OIDC_JWKS")))

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "legacy")
    fun installsTheLegacyMigrations() {
        base.locations(*env("ERP_LEGACY_LOCATIONS").split(',').toTypedArray()).load().migrate()
        base.dataSource.connection.use { connection ->
            val tables = connection.createStatement().executeQuery(
                "select table_name from information_schema.tables where table_schema = database() " +
                    "and table_type = 'BASE TABLE' and table_name not like 'flyway\\_%' order by 1",
            ).use { generateSequence { if (it.next()) it.getString(1) else null }.toList() }
            val counts = tables.map { table ->
                connection.createStatement().executeQuery("select count(*) from `$table`")
                    .use {
                        check(it.next())
                        "$table=${it.getLong(1)}"
                    }
            }
            check(counts.any { !it.endsWith("=0") }) { "O legado precisa de registros para o ensaio" }
            File(env("ERP_RECENT_COUNTS")).writeText(counts.joinToString("\n"))
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "schema")
    fun appliesTheBaselinesUpToTheViews() = core("2")

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "triggers")
    fun completesTheBaselines() = core("latest")

    private fun core(target: String) {
        for (module in listOf(PlatformSchema().platformSchemaModule(), ErpSchema().erpSchemaModule())) {
            module.configure(base, SchemaModule.CLASSPATH).target(target).load().migrate()
        }
    }
}
