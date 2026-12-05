package erp

import erp.shared.adapters.persistence.Migrations
import erp.shared.web.DirectoryStatus
import erp.shared.web.Readiness
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationInfo
import org.flywaydb.core.api.MigrationInfoService
import org.flywaydb.core.api.MigrationState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

/** P0.12: a API só se declara pronta com migrações aplicadas em cada módulo (ADR 0011), nenhuma falhada, e o diretório configurado. */
@Tag("unit")
class ReadinessTest {
    private fun module(vararg states: MigrationState): Flyway {
        val applied = states.map { state -> mock(MigrationInfo::class.java).also { doReturn(state).`when`(it).state } }
        val info = mock(MigrationInfoService::class.java).also { doReturn(applied.toTypedArray()).`when`(it).applied() }
        return mock(Flyway::class.java).also { doReturn(info).`when`(it).info() }
    }

    private fun readiness(configured: Boolean, vararg states: MigrationState) =
        readiness(configured, module(*states), module(MigrationState.SUCCESS))

    private fun readiness(configured: Boolean, vararg modules: Flyway): Readiness {
        val migrations = mock(Migrations::class.java).also { doReturn(modules.toList()).`when`(it).modules }
        return Readiness(
            migrations,
            object : DirectoryStatus {
                override val configured = configured
            },
        )
    }

    @Test fun readyOnlyWithMigrationsAndDirectory() {
        val ready = readiness(true, MigrationState.SUCCESS, MigrationState.SUCCESS).ready()
        assertEquals(200, ready.statusCode.value())
        assertEquals(mapOf("ready" to true), ready.body)
        assertEquals(mapOf("migrations" to 2, "directoryConfigured" to true), readiness(true, MigrationState.SUCCESS).detail())
    }

    @Test fun notReadyWithoutAppliedMigrationsOrDirectory() {
        val noMigrations = readiness(true, MigrationState.FAILED, MigrationState.PENDING).ready()
        assertEquals(503, noMigrations.statusCode.value())
        assertEquals(mapOf("ready" to false), noMigrations.body)
        assertEquals(503, readiness(false, MigrationState.SUCCESS).ready().statusCode.value())
    }

    @Test fun notReadyWithAFailedMigration() {
        val ready = readiness(true, MigrationState.SUCCESS, MigrationState.FAILED).ready()
        assertEquals(503, ready.statusCode.value())
        assertEquals(mapOf("ready" to false), ready.body)
    }

    @Test fun notReadyWhileAnyModuleLacksMigrations() {
        val ready = readiness(true, module(MigrationState.SUCCESS), module(MigrationState.PENDING)).ready()
        assertEquals(503, ready.statusCode.value())
    }
}
