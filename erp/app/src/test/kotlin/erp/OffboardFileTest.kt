package erp

import erp.harness.RepoFiles
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.ConnectionCallback

/**
 * A primeira instrução do arquivo de saída de um cliente (`REFUSES_TRIGGERS`, scripts/offboard_tenant.py), executada como está no
 * script: recusa o banco que tem gatilhos e deixa passar o que não tem. O `delimiter` é do cliente, e não vai ao servidor.
 */
@SpringBootTest
class OffboardFileTest {
    private val refusal = checkNotNull(
        Regex("""begin not atomic.*?\nend""", RegexOption.DOT_MATCHES_ALL)
            .find(RepoFiles.root.resolve("scripts/offboard_tenant.py").readText().replace("\r\n", "\n")),
    ).value

    @Test
    fun theFileRefusesADatabaseWithTriggers() {
        val refused = assertThrows<DataAccessException> { schemaOwner().execute(refusal) }
        assertTrue("Banco com gatilhos" in "${refused.message}", refused.message)
    }

    @Test
    fun theFileLoadsIntoADatabaseWithoutTriggers() {
        schemaOwner().execute(
            ConnectionCallback { connection ->
                connection.catalog = "information_schema"
                connection.createStatement().use { statement -> assertDoesNotThrow<Boolean> { statement.execute(refusal) } }
            },
        )
    }
}
