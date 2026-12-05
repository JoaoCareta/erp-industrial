package erp.portrait

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.fail
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Compara [current] com `src/test/resources/contract/<name>`, como o `DomainJsonContractTest`. Sem o arquivo, cria-o e
 * reprova pedindo revisão; para aceitar uma mudança de propósito, apague o arquivo e rode de novo.
 */
fun assertMatchesContract(name: String, current: String) {
    val recorded = Persona::class.java.getResource("/contract/$name")?.readText()
    if (recorded == null) {
        val file = Path.of("src/test/resources/contract/$name")
        Files.createDirectories(file.parent)
        Files.writeString(file, current + "\n")
        fail<Nothing>("Retrato criado em $file; revise e rode de novo")
    }
    assertEquals(recorded.replace("\r\n", "\n").trim(), current)
}

fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
