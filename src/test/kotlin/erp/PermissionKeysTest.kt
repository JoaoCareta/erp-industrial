package erp

import erp.access.api.AuditedOperation
import erp.access.api.Correction
import erp.access.domain.AuditAction
import erp.access.domain.Authority
import erp.access.domain.PermissionCatalog
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.io.path.Path
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Toda chave de permissão escrita no back ou no front existe no catálogo. A chave é texto (vem do banco e da tela);
 * um erro de digitação compilaria e negaria o acesso calado, porque chave desconhecida vale como negada.
 */
@Tag("architecture")
class PermissionKeysTest {
    @Test fun everyPermissionLiteralIsInTheCatalog() {
        val found = sequenceOf("src/main/kotlin", "frontend/src")
            .flatMap { root -> Files.walk(Path(root)).use { it.toList() } }
            .filter { it.name.substringAfterLast('.') in setOf("kt", "ts", "tsx") && ".test." !in it.name }
            .flatMap { file -> LITERAL.findAll(file.readText()).map { file.name to it.groupValues[1] } }
            .toList()
        assertTrue(found.size > 100, "a busca não achou as chaves: ${found.size}")
        assertEquals(emptyList<Pair<String, String>>(), found.filterNot { (_, key) -> known(key) })
    }

    /** O front tipa as chaves pelo `docs/openapi.json`; os enums de lá são exatamente o que o back pode mandar. */
    @Test fun theFrontTypesListEveryKeyTheBackSends() {
        val schemas = JsonMapper.builder().build().readTree(File("docs/openapi.json"))["components"]["schemas"]
        fun enum(name: String) = schemas[name]["enum"].let { values -> (0 until values.size()).map { values[it].stringValue() } }.toSet()
        val everything = Authority(UUID.randomUUID(), GroupId("g"), true, true, emptyList(), emptyList(), emptySet(), emptySet())
        assertEquals(everything.advertised().toSet(), enum("WorkAction"))
        assertEquals(PermissionCatalog.keys, enum("PermissionKey"))
        assertEquals(PermissionCatalog.capabilities.map { it.key }.toSet(), enum("Capability"))
    }

    @Test fun aTypoIsCaught() {
        assertTrue(known("orders.close") && known("production.close") && known("costs.write.unit") && known("orders."))
        assertTrue(known("orders.correct.unit"))
        assertTrue(!known("orders.clsoe") && !known("orders.data.cots") && !known("sales.wirte.unit"))
    }

    private fun known(key: String) = key.endsWith('.') || // prefixo de uma chave montada no código
        PermissionCatalog.canonical(key) in PermissionCatalog.keys ||
        PermissionCatalog.capabilities.any { it.key == key } ||
        AuditAction.entries.any { it.key == key } ||
        Correction.entries.any { it.key == key } || // ação gravada na auditoria, não permissão
        AuditedOperation.entries.any { it.key == key } ||
        key in NOT_PERMISSIONS ||
        UNIT.matches(key) && key.substringBefore('.') in MODULES

    private companion object {
        val MODULES = PermissionCatalog.modules.map { it.id }
        val LITERAL = Regex(
            "[\"']((?:" + (MODULES + listOf("production", "access", "people", "teams", "profiles", "sectors")).joinToString("|") +
                ")\\.[a-zA-Z.]*)[\"']",
        )

        /** Ações que a interface recebe para valer na fábrica toda (`Authority.advertised`). */
        val UNIT = Regex("\\w+\\.(write\\.|stock\\.|simulate\\.|correct\\.)?unit")

        /** Textos com cara de chave que não são permissão: nomes dos comandos de envio do front (rascunho e reenvio). */
        val NOT_PERMISSIONS = setOf("outsourcing.dispatch", "sales.sale", "sales.opening", "planning.pieces", "purchases.register")
    }
}
