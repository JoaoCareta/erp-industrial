package erp

import erp.harness.RepoFiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * ADR 0011 (M2, M3): cada módulo numera as próprias migrações de 1 em diante, sem repetir e sem pular, e o nome segue
 * `V<n>__<contexto>_<o_que_muda>.sql` em inglês e snake_case. Duas branches que criam o mesmo número: a segunda renumera.
 */
@Tag("architecture")
class MigrationLayoutTest {
    @Test fun everyModuleNumbersItsMigrationsWithoutGapsOrRepeats() {
        val modules = listOf("db/platform", "db/erp", "seed/demo").map(RepoFiles::resource)
        assertEquals(emptyList<String>(), everyModuleNumbersItsMigrationsWithoutGapsOrRepeats(modules))
    }

    @Test fun theCollationCallbackIsTheOnlyFileOutsideTheModules() {
        assertEquals(emptyList<String>(), theCollationCallbackIsTheOnlyFileOutsideTheModules(RepoFiles.resources("db")))
    }

    companion object {
        private val name = Regex("""V([1-9]\d*)__[a-z][a-z0-9]*(?:_[a-z0-9]+)*\.sql""")

        /** Recebe as pastas dos módulos de migração. */
        fun everyModuleNumbersItsMigrationsWithoutGapsOrRepeats(modules: List<File>): List<String> = modules.flatMap { module ->
            val files = module.listFiles().orEmpty().map { it.name }.sorted()
            val versions = files.mapNotNull { name.matchEntire(it)?.groupValues?.get(1)?.toInt() }.sorted()
            files.filterNot(name::matches).map { "Nome fora do padrão em $module: $it" } +
                if (versions == (1..versions.size).toList()) emptyList() else listOf("Numeração de $module: $versions")
        }

        /** Recebe as pastas `db` de cada módulo: nelas só ficam as pastas dos módulos e um só callback, o da collation. */
        fun theCollationCallbackIsTheOnlyFileOutsideTheModules(dbs: List<File>): List<String> {
            val loose = dbs.flatMap { db -> db.listFiles().orEmpty().filter { it.isFile }.map { "Arquivo solto em $db: ${it.name}" } }
            val callback = dbs.flatMap { db -> db.resolve("callback").list().orEmpty().toList() }
            return loose + if (callback == listOf("beforeEachMigrate.sql")) emptyList() else listOf("Callbacks em $dbs: $callback")
        }
    }
}
