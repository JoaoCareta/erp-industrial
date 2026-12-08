package erp

import erp.engineering.adapters.web.publishedVersion
import erp.shared.kernel.Shown
import erp.shared.web.ValueJson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime

/** ADR 0004: a versão publicada sai com o corpo gravado pela release que publicou, sem reserializar pelo tipo atual. */
@Tag("unit")
class PublishedBodyTest {
    private val json = JsonMapper.builder().addModule(ValueJson().kernelValues()).build()

    /**
     * Corpo de uma release antiga: sem `output` (campo novo de `PublicationSnapshot`), com uma chave que o tipo atual
     * não conhece, chaves fora da ordem das propriedades e quantidades no limite de precisão do razão.
     */
    private val oldRelease =
        """{"sheet":{"pieces":[{"partId":"5b1f6c1e-0000-4000-8000-000000000001","quantity":2,"steps":["corte","pintura"]}],""" +
            """"materials":[{"materialId":"5b1f6c1e-0000-4000-8000-000000000002","unitId":"5b1f6c1e-0000-4000-8000-000000000003",""" +
            """"quantity":999999999999.999999},{"materialId":"5b1f6c1e-0000-4000-8000-000000000004",""" +
            """"unitId":"5b1f6c1e-0000-4000-8000-000000000003","quantity":0.1234560}]},""" +
            """"product":{"id":"5b1f6c1e-0000-4000-8000-000000000005","code":"KIT","name":"Kit Ação"},""" +
            """"legacyNote":"campo de uma release anterior","parts":[],"materials":[]}"""

    @Test fun publishedBodyIsReturnedAsRecorded() {
        val published = json.publishedVersion(oldRelease, 3, LocalDateTime.of(2026, 11, 30, 14, 5, 9), Shown.Account("Ana", removed = true))
        val added = ""","version":3,"publishedAt":"2026-11-30T14:05:09+00:00","actor":"Ana (Removido)"}"""
        assertEquals(oldRelease.dropLast(1) + added, json.writeValueAsString(published))
    }

    /**
     * Composição, Fase 2: a ficha do subproduto mora na mesma tabela, com `kind = "subproduct"` no corpo. O corpo sem `kind`
     * é ficha de produto, como todos os gravados antes da composição: a leitura não acrescenta `kind` nem reescreve o corpo.
     */
    @Test fun aBodyWithoutKindIsAProductSheetAndStaysAsRecorded() {
        val at = LocalDateTime.of(2026, 12, 8, 9, 30)
        val added = ""","version":1,"publishedAt":"2026-12-08T09:30:00+00:00"}"""
        val product = json.writeValueAsString(json.publishedVersion(oldRelease, 1, at, null))
        assertEquals(oldRelease.dropLast(1) + added, product)
        assertFalse("\"kind\"" in product)
        val subproduct =
            """{"subproduct":{"code":"PBP"},"sheet":{"materials":[],"steps":["pintura"],"stageMinutes":{"pintura":10}},""" +
                """"materials":[],"kind":"subproduct"}"""
        assertEquals(subproduct.dropLast(1) + added, json.writeValueAsString(json.publishedVersion(subproduct, 1, at, null)))
    }

    @Test fun actorIsLeftOutWithoutPeopleAccess() {
        val published = json.publishedVersion("""{"product":{"code":"KIT"}}""", 1, LocalDateTime.of(2026, 1, 2, 3, 4, 5), null)
        assertEquals(
            """{"product":{"code":"KIT"},"version":1,"publishedAt":"2026-01-02T03:04:05+00:00"}""",
            json.writeValueAsString(published),
        )
    }
}
