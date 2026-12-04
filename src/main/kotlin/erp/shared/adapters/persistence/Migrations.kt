package erp.shared.adapters.persistence

import erp.shared.kernel.Keyed
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.configuration.Configuration
import org.flywaydb.core.api.configuration.FluentConfiguration
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.context.annotation.Bean
import org.springframework.stereotype.Component

/**
 * Módulos do banco (ADR 0011). Cada um tem a própria pasta de migrações e o próprio histórico do Flyway, e eles sobem
 * nesta ordem: a plataforma (acesso) primeiro, porque o ERP tem FKs para ela; a demonstração por último, só quando
 * ligada. O callback de collation vale para todos.
 */
enum class SchemaModule(override val key: String, private val location: String) : Keyed {
    PLATFORM("platform", "db/platform"),
    ERP("erp", "db/erp"),
    DEMO("demo", "seed/demo"),
    ;

    val history get() = "flyway_history_$key"

    override fun toString() = key

    /**
     * A configuração de base (conexão, conta de migração, placeholders) com a pasta e o histórico do módulo. [root] é
     * de onde vêm as pastas: o classpath, ou outra revisão extraída em disco no ensaio de upgrade.
     */
    fun configure(base: Configuration, root: String = CLASSPATH): FluentConfiguration =
        Flyway.configure().configuration(base).locations(root + location, root + CALLBACK).table(history).apply {
            // O banco já tem as tabelas da plataforma quando os outros módulos sobem: eles começam o próprio histórico
            // numa linha de base V0 e aplicam da V1 em diante. Só a plataforma recusa um banco que não reconhece.
            if (this@SchemaModule != PLATFORM) baselineOnMigrate(true).baselineVersion("0")
        }

    companion object {
        const val CLASSPATH = "classpath:"
        const val CALLBACK = "db/callback"
    }
}

/**
 * As instâncias do Flyway, uma por módulo, derivadas da configuração que o Spring Boot monta (`spring.flyway.*`).
 * `ERP_MIGRATIONS_ROOT` só serve ao ensaio de upgrade (`filesystem:` de outra revisão).
 * A plataforma sobe primeiro e sem `baselineOnMigrate`: diante de um banco com tabelas e sem o histórico dela (o banco
 * antigo, por exemplo), a API recusa subir em vez de criar o que já existe.
 */
@Component
class Migrations(
    flyway: Flyway,
    @param:Value("\${ERP_DEMO:false}") demo: Boolean,
    @param:Value("\${ERP_MIGRATIONS_ROOT:classpath:}") root: String,
) {
    val modules: List<Flyway> =
        SchemaModule.entries.filter { demo || it != SchemaModule.DEMO }.map { it.configure(flyway.configuration, root).load() }

    fun migrate() = modules.forEach { it.migrate() }

    /** O Spring Boot chama a estratégia antes de liberar o acesso ao banco: os módulos migram em ordem. */
    @Bean
    fun migrationStrategy() = FlywayMigrationStrategy { migrate() }
}
