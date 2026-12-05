package erp.portrait

import erp.harness.RepoFiles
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
        val file = RepoFiles.root.resolve("erp/app/src/test/resources/contract/$name").toPath()
        Files.createDirectories(file.parent)
        Files.writeString(file, current + "\n")
        fail<Nothing>("Retrato criado em $file; revise e rode de novo")
    }
    val expected = recorded.replace("\r\n", "\n").trim()
    if (expected != current) {
        // O retrato atual fica ao lado, para comparar com `git diff --no-index` em vez de ler a mensagem da asserção.
        val actual = Path.of("build/portrait/$name")
        Files.createDirectories(actual.parent)
        Files.writeString(actual, current + "\n")
    }
    assertEquals(expected, current, "retrato diferente; o atual está em build/portrait/$name")
}

fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
