package erp.harness

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

@Tag("architecture")
class RepoFilesTest {
    @Test fun kotlinMainFindsTheApplication() {
        assertTrue(RepoFiles.kotlinMain().any { it.name == "Application.kt" })
    }

    @Test fun aModuleWithoutSourceFailsInsteadOfPassingEmpty(@TempDir root: File) {
        root.resolve("settings.gradle.kts").writeText("include(\":erp:stock\", \":erp:costs\")\n")
        root.resolve("erp/stock/src/main/kotlin/erp/stock/Stock.kt").apply { parentFile.mkdirs() }.writeText("package erp.stock\n")
        assertEquals(listOf("erp/stock", "erp/costs"), RepoFiles.modules(root).map { it.relativeTo(root).invariantSeparatorsPath })
        assertThrows<IllegalStateException> { RepoFiles.kotlinMain(root) }
    }

    @Test fun resourceFindsASingleFolder() {
        assertTrue(RepoFiles.resource("db/erp").isDirectory)
    }

    @Test fun resourcesFailInsteadOfReturningNothing(@TempDir root: File) {
        root.resolve("settings.gradle.kts").writeText("include(\":erp:stock\")\n")
        assertThrows<IllegalStateException> { RepoFiles.resources("db", root) }
    }

    @Test fun packageComesFromThePackageLine() {
        assertEquals("erp.harness", RepoFiles.packageOf(RepoFiles.kotlinTest().first { it.name == "RepoFiles.kt" }))
    }
}
