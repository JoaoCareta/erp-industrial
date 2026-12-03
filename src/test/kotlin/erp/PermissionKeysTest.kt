package erp

import erp.access.domain.PermissionCatalog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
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

    @Test fun aTypoIsCaught() {
        assertTrue(known("orders.close") && known("production.close") && known("costs.write.unit") && known("orders."))
        assertTrue(!known("orders.clsoe") && !known("orders.data.cots") && !known("sales.wirte.unit"))
    }

    private fun known(key: String) = key.endsWith('.') || // prefixo de uma chave montada no código
        PermissionCatalog.canonical(key) in PermissionCatalog.keys ||
        key in PermissionCatalog.capabilities ||
        key in NOT_PERMISSIONS ||
        UNIT.matches(key) && key.substringBefore('.') in MODULES

    private companion object {
        val MODULES = PermissionCatalog.modules.map { it.id }
        val LITERAL = Regex(
            "[\"']((?:" + (MODULES + listOf("production", "access", "people", "teams", "profiles", "sectors")).joinToString("|") +
                ")\\.[a-zA-Z.]*)[\"']",
        )

        /** Ações que a interface recebe para valer na fábrica toda (`Authority.advertised`). */
        val UNIT = Regex("\\w+\\.(write\\.|stock\\.|simulate\\.)?unit")

        /** Textos com cara de chave que não são permissão: ações do histórico de auditoria e comandos de envio do front. */
        val NOT_PERMISSIONS = setOf(
            "team.create", "team.update", "team.remove", "admin.grant", "admin.revoke",
            "access.grant", "access.revoke", "access.rule", "access.profile",
            "outsourcing.dispatch", "sales.sale", "sales.opening", "planning.pieces", "purchases.register",
        )
    }
}
