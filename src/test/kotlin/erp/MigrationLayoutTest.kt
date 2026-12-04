package erp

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
    private val modules = listOf("db/platform", "db/erp", "seed/demo").map { File("src/main/resources/$it") }
    private val name = Regex("""V([1-9]\d*)__[a-z][a-z0-9]*(?:_[a-z0-9]+)*\.sql""")

    @Test fun everyModuleNumbersItsMigrationsWithoutGapsOrRepeats() {
        for (module in modules) {
            val files = module.listFiles().orEmpty().map { it.name }.sorted()
            assertEquals(emptyList<String>(), files.filterNot(name::matches), "Nome fora do padrão em $module")
            val versions = files.map { checkNotNull(name.matchEntire(it)).groupValues[1].toInt() }.sorted()
            assertEquals((1..versions.size).toList(), versions, "Numeração de $module")
        }
    }

    @Test fun theCollationCallbackIsTheOnlyFileOutsideTheModules() {
        val loose = File("src/main/resources/db").listFiles().orEmpty().filter { it.isFile }.map { it.name }
        assertEquals(emptyList<String>(), loose)
        assertEquals(listOf("beforeEachMigrate.sql"), File("src/main/resources/db/callback").list().orEmpty().toList())
    }
}
