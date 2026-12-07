package erp.portrait

import erp.harness.RepoFiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Compara [current] com `src/test/resources/contract/<name>`, como o `DomainJsonContractTest`. Sem o arquivo, cria-o e
 * reprova pedindo revisão. Para aceitar uma mudança de propósito, `verify.ps1 -Stage Portraits -Update` (que liga
 * [UPDATE_PORTRAITS]) grava o retrato atual por cima do comitado, e a revisão fica com a diferença no git.
 */
fun assertMatchesContract(name: String, current: String) {
    val expected = Persona::class.java.getResource("/contract/$name")?.readText()?.replace("\r\n", "\n")?.trim()
    if (expected != current && (expected == null || System.getenv(UPDATE_PORTRAITS) == "true")) {
        val file = RepoFiles.root.resolve("erp/app/src/test/resources/contract/$name").toPath()
        Files.createDirectories(file.parent)
        Files.writeString(file, current + "\n")
        assertNotNull(expected, "Retrato criado em $file; revise e rode de novo")
        return
    }
    if (expected != current) {
        // O retrato atual fica ao lado, para comparar com `git diff --no-index` em vez de ler a mensagem da asserção.
        val actual = Path.of("build/portrait/$name")
        Files.createDirectories(actual.parent)
        Files.writeString(actual, current + "\n")
    }
    assertEquals(expected, current, "retrato diferente; o atual está em build/portrait/$name")
}

/** Variável de ambiente com que o `verify.ps1 -Stage Portraits -Update` pede os retratos regravados. */
const val UPDATE_PORTRAITS = "ERP_PORTRAIT_UPDATE"

fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
