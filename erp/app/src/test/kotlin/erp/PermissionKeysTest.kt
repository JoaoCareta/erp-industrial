package erp

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import erp.access.api.Correction
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.PermissionCatalog
import erp.harness.RepoFiles
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.util.UUID

/**
 * Toda chave de permissão escrita no back ou no front existe no catálogo. A chave é texto (vem do banco e da tela);
 * um erro de digitação compilaria e negaria o acesso calado, porque chave desconhecida vale como negada.
 */
@Tag("architecture")
class PermissionKeysTest {
    @Test fun everyPermissionLiteralIsInTheCatalog() {
        val files = RepoFiles.kotlinMain() + RepoFiles.root.resolve("frontend/packages").walk()
        val found = literals(files)
        assertTrue(found.size > 100, "a busca não achou as chaves: ${found.size}")
        assertEquals(emptyList<String>(), everyPermissionLiteralIsInTheCatalog(files))
    }

    @Test fun theFrontTypesListEveryKeyTheBackSends() {
        assertEquals(emptyList<String>(), theFrontTypesListEveryKeyTheBackSends(RepoFiles.doc("openapi.json")))
    }

    @Test fun aTypoIsCaught() {
        assertTrue(known("orders.close") && known("production.close") && known("costs.write.unit") && known("orders."))
        assertTrue(known("orders.correct.unit"))
        assertTrue(!known("orders.clsoe") && !known("orders.data.cots") && !known("sales.wirte.unit"))
    }

    companion object {
        private fun literals(files: List<File>) = files.filter { it.extension in setOf("kt", "ts", "tsx") && ".test." !in it.name }
            .flatMap { file -> LITERAL.findAll(file.readText()).map { file.name to it.groupValues[1] } }

        fun everyPermissionLiteralIsInTheCatalog(files: List<File>): List<String> =
            literals(files).filterNot { (_, key) -> known(key) }.map { (file, key) -> "$file: $key" }

        /** O front tipa as chaves pelo `docs/openapi.json`; os enums de lá são exatamente o que o back pode mandar. */
        fun theFrontTypesListEveryKeyTheBackSends(openapi: File): List<String> {
            val schemas = JsonMapper.builder().build().readTree(openapi)["components"]["schemas"]
            fun enum(name: String) =
                schemas[name]["enum"].let { values -> (0 until values.size()).map { values[it].stringValue() } }.toSet()
            val everything = Authority(UUID.randomUUID(), GroupId("g"), true, true, emptyList(), emptyList(), emptySet(), emptySet())
            val back = mapOf(
                "WorkAction" to everything.advertised().toSet(),
                "PermissionKey" to PermissionCatalog.keys,
                "Capability" to PermissionCatalog.capabilities.map { it.key }.toSet(),
            )
            return back.flatMap { (name, keys) ->
                val front = enum(name)
                (keys - front).map { "$name: falta $it no front" } + (front - keys).map { "$name: o back não manda $it" }
            }
        }

        /** As chaves das operações auditadas de todos os contextos. */
        private val audited by lazy {
            val production = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("erp")
            BoundariesTest.auditedKeys(production).map { it.second }.toSet()
        }

        private fun known(key: String) = key.endsWith('.') || // prefixo de uma chave montada no código
            PermissionCatalog.canonical(key) in PermissionCatalog.keys ||
            PermissionCatalog.capabilities.any { it.key == key } ||
            AuditAction.entries.any { it.key == key } ||
            Correction.entries.any { it.key == key } || // ação gravada na auditoria, não permissão
            key in audited ||
            key in NOT_PERMISSIONS ||
            UNIT.matches(key) && key.substringBefore('.') in MODULES

        private val MODULES = PermissionCatalog.modules.map { it.id }
        private val LITERAL = Regex(
            "[\"']((?:" + (MODULES + listOf("production", "access", "people", "teams", "profiles", "sectors")).joinToString("|") +
                ")\\.[a-zA-Z.]*)[\"']",
        )

        /** Ações que a interface recebe para valer na fábrica toda (`Authority.advertised`). */
        private val UNIT = Regex("\\w+\\.(write\\.|stock\\.|simulate\\.|correct\\.)?unit")

        /** Textos com cara de chave que não são permissão: nomes dos comandos de envio do front (rascunho e reenvio). */
        private val NOT_PERMISSIONS = setOf("outsourcing.dispatch", "sales.sale", "purchases.register")
    }
}
