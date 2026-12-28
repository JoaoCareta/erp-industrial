package erp.shared.adapters.persistence

import erp.shared.kernel.Keyed
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationState
import org.flywaydb.core.api.configuration.Configuration
import org.flywaydb.core.api.configuration.FluentConfiguration
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.context.annotation.Bean
import org.springframework.stereotype.Component

/**
 * Um módulo do banco (ADR 0011), registrado como bean por quem é dono das migrações dele. Cada um tem a própria pasta de
 * migrações e o próprio histórico do Flyway, e eles sobem pela [order]: a plataforma (acesso) primeiro, porque o ERP
 * tem FKs para ela; a demonstração por último, só quando ligada. O callback de collation vale para todos.
 */
data class SchemaModule(override val key: String, val location: String, val order: Int, val baseline: Boolean) : Keyed {
    val history get() = "flyway_history_$key"

    /**
     * A configuração de base (conexão, conta de migração, placeholders) com a pasta e o histórico do módulo. [root] é
     * de onde vêm as pastas: o classpath, ou outra revisão extraída em disco no ensaio de upgrade.
     */
    fun configure(base: Configuration, root: String): FluentConfiguration =
        Flyway.configure().configuration(base).locations(root + location, root + CALLBACK).table(history).apply {
            // O banco já tem as tabelas da plataforma quando os outros módulos sobem: eles começam o próprio histórico
            // numa linha de base V0 e aplicam da V1 em diante. Só a plataforma recusa um banco que não reconhece.
            if (baseline) baselineOnMigrate(true).baselineVersion("0")
        }

    companion object {
        const val CLASSPATH = "classpath:"
        const val CALLBACK = "db/callback"
    }
}

/** O que o histórico de um módulo diz da versão no ar: quantas migrações valem e quantas falharam. */
data class SchemaHistory(val applied: Int, val failed: Int) {
    val finished get() = applied > 0 && failed == 0

    companion object {
        /**
         * A migração de uma versão mais nova que falhou não conta como falha: depois da volta, a versão no ar não a conhece
         * nem depende dela, e contá-la impediria a própria volta de ficar pronta.
         */
        fun of(history: List<MigrationState>) = SchemaHistory(
            history.count { it.isApplied && !it.isFailed },
            history.count { it.isFailed && it != MigrationState.FUTURE_FAILED },
        )
    }
}

/**
 * As instâncias do Flyway, uma por módulo registrado, na ordem de [SchemaModule.order], derivadas da configuração que o
 * Spring Boot monta (`spring.flyway.*`). `ERP_MIGRATIONS_ROOT` só serve ao ensaio de upgrade (`filesystem:` de outra
 * revisão). A plataforma sobe primeiro e sem `baselineOnMigrate`: diante de um banco com tabelas e sem o histórico dela
 * (o banco antigo, por exemplo), a API recusa subir em vez de criar o que já existe.
 */
@Component
class Migrations(flyway: Flyway, registered: List<SchemaModule>, @param:Value("\${ERP_MIGRATIONS_ROOT:classpath:}") root: String) {
    /** Os módulos na ordem em que sobem; duas chaves iguais dividiriam o mesmo histórico do Flyway. */
    val schemas: List<SchemaModule> = registered.sortedBy { it.order }.also { schemas ->
        val repeated = schemas.groupBy { it.key }.filterValues { it.size > 1 }.keys
        require(repeated.isEmpty()) { "Módulos de esquema com a mesma chave: $repeated" }
    }

    val modules: List<Flyway> = schemas.map { it.configure(flyway.configuration, root).load() }

    @Volatile
    private var finished: List<SchemaHistory> = emptyList()

    /**
     * O histórico de cada módulo, lido uma vez, ao fim da partida: ele só muda com outra partida, e lê-lo abre conexões
     * fora do pool. Vazio enquanto as migrações não terminam.
     */
    val history: List<SchemaHistory> get() = finished

    fun migrate() {
        modules.forEach { it.migrate() }
        finished = modules.map { module -> SchemaHistory.of(module.info().applied().map { it.state }) }
    }

    /** O Spring Boot chama a estratégia antes de liberar o acesso ao banco: os módulos migram em ordem. */
    @Bean
    fun migrationStrategy() = FlywayMigrationStrategy { migrate() }
}
