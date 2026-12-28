package erp

import erp.shared.adapters.persistence.DatabaseProbe
import erp.shared.adapters.persistence.Migrations
import erp.shared.adapters.persistence.SchemaHistory
import erp.shared.web.DirectoryStatus
import erp.shared.web.Readiness
import org.flywaydb.core.api.MigrationState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

/** P0.12: a API só se declara pronta com migrações aplicadas em cada módulo (ADR 0011), nenhuma falhada, e o diretório configurado. */
@Tag("unit")
class ReadinessTest {
    private fun module(vararg states: MigrationState) = SchemaHistory.of(states.toList())

    private fun readiness(configured: Boolean, vararg states: MigrationState) =
        readiness(configured, listOf(module(*states), module(MigrationState.SUCCESS)))

    private fun readiness(configured: Boolean, history: List<SchemaHistory>, answers: Boolean = true) = Readiness(
        mock(Migrations::class.java).also { doReturn(history).`when`(it).history },
        mock(DatabaseProbe::class.java).also { doReturn(answers).`when`(it).answers() },
        object : DirectoryStatus {
            override val configured = configured
        },
    )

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

    @Test fun aFailedMigrationOfANewerVersionDoesNotCount() {
        assertEquals(200, readiness(true, MigrationState.SUCCESS, MigrationState.FUTURE_FAILED).ready().statusCode.value())
        assertEquals(503, readiness(true, MigrationState.FUTURE_FAILED).ready().statusCode.value())
        assertEquals(503, readiness(true, MigrationState.SUCCESS, MigrationState.MISSING_FAILED).ready().statusCode.value())
    }

    @Test fun notReadyWhileTheDatabaseDoesNotAnswer() {
        val ready = readiness(true, listOf(module(MigrationState.SUCCESS)), answers = false).ready()
        assertEquals(503, ready.statusCode.value())
        assertEquals(mapOf("ready" to false), ready.body)
    }

    @Test fun notReadyWhileAnyModuleLacksMigrations() {
        val ready = readiness(true, listOf(module(MigrationState.SUCCESS), module(MigrationState.PENDING))).ready()
        assertEquals(503, ready.statusCode.value())
        assertEquals(503, readiness(true, emptyList()).ready().statusCode.value())
    }
}
