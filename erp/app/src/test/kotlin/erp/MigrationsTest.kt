package erp

import erp.shared.adapters.persistence.Migrations
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** ADR 0011: um Flyway por módulo, na ordem; só a plataforma recusa banco sem histórico; demonstração só se ligada. */
@Tag("unit")
class MigrationsTest {
    private fun modules(demo: Boolean) = Migrations(Flyway.configure().load(), demo, "classpath:").modules.map { it.configuration }

    @Test fun platformFirstAndOnlyItRefusesAnUnknownDatabase() {
        val modules = modules(demo = false)
        assertEquals(listOf("flyway_history_platform", "flyway_history_erp"), modules.map { it.table })
        assertEquals(listOf(false, true), modules.map { it.isBaselineOnMigrate })
        assertEquals(setOf("classpath:db/erp", "classpath:db/callback"), modules[1].locations.map { it.toString() }.toSet())
    }

    @Test fun demoOnlyWhenEnabled() {
        assertEquals("flyway_history_demo", modules(demo = true).last().table)
    }
}
