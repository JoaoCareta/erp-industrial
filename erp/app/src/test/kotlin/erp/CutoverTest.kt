package erp

import erp.access.adapters.persistence.PlatformSchema
import erp.shared.adapters.persistence.SchemaModule
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Passos do corte (ADR 0011 e 0036) que o Spring não faz, num banco dado por `DB_URL` com a conta de migração:
 * - `recent`: leva a cópia da produção à última versão antes do reset, com as migrações de `ERP_MIGRATIONS_ROOT`
 *   (scripts/cutover.py exige as mesmas colunas nos dois bancos);
 * - `schema`: aplica as baselines de platform e erp até as visões (V2), o destino que scripts/cutover.py carrega;
 * - `triggers`: completa as baselines (os gatilhos entram depois da carga).
 * A API não serve para isso: diante do banco antigo ela recusa subir, que é o que o corte quer em produção.
 * Sem Spring, mas com banco: a tag o mantém fora das suítes unitária e de mutação.
 */
@Tag("cutover")
@EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "recent|schema|triggers")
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
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "recent")
    fun levelsTheSourceWithTheLastVersionBeforeTheReset() = core("latest", env("ERP_MIGRATIONS_ROOT"))

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "schema")
    fun appliesTheBaselinesUpToTheViews() = core("2")

    @Test
    @EnabledIfEnvironmentVariable(named = "ERP_CUTOVER", matches = "triggers")
    fun completesTheBaselines() = core("latest")

    private fun core(target: String, root: String = SchemaModule.CLASSPATH) {
        for (module in listOf(PlatformSchema().platformSchemaModule(), ErpSchema().erpSchemaModule())) {
            module.configure(base, root).target(target).load().migrate()
        }
    }
}
