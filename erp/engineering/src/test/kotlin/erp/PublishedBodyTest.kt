package erp

import erp.engineering.adapters.web.publishedVersion
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PublicationSnapshot
import erp.shared.kernel.Shown
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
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

    private val domain = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    /** O corpo de uma Vila publicada antes da composição: roteiro e corte na linha da peça, a placa como material do produto. */
    private val beforeComposition =
        """{"product":{"id":"5b1f6c1e-0000-4000-8000-000000000005","kind":"product","value":{"code":"VN1","name":"Vila"}},""" +
            """"sheet":{"pieces":[{"partId":"5b1f6c1e-0000-4000-8000-000000000001","quantity":2,"steps":["Corte Laser","Pintura"],""" +
            """"thicknessMm":3,"piecesPerPlate":4,"piecesPerCut":8,"minutesPerCut":1.6,"stageMinutes":{"Pintura":2}}],""" +
            """"materials":[{"materialId":"5b1f6c1e-0000-4000-8000-000000000002","unitId":"5b1f6c1e-0000-4000-8000-000000000003",""" +
            """"quantity":0.1234560}]},"parts":[{"id":"5b1f6c1e-0000-4000-8000-000000000001","kind":"part",""" +
            """"value":{"code":"CAS","name":"Casinha"}}],"materials":[{"material":{"id":"5b1f6c1e-0000-4000-8000-000000000002",""" +
            """"kind":"material","value":{"code":"MDF","name":"MDF 3 mm","categoryId":"5b1f6c1e-0000-4000-8000-000000000006",""" +
            """"unitId":"5b1f6c1e-0000-4000-8000-000000000003"}},"unit":{"id":"5b1f6c1e-0000-4000-8000-000000000003","kind":"unit",""" +
            """"value":{"code":"PL","name":"Placa","dimension":"1x1"}},"category":{"id":"5b1f6c1e-0000-4000-8000-000000000006",""" +
            """"kind":"category","value":{"code":"MAD","name":"Madeira"}}}]}"""

    /**
     * Composição, 4.6: o formato antigo é lido igual. Sem `partSheets`, a peça segue o roteiro e o corte da linha, e os
     * materiais do kit são os do produto, com a quantidade gravada; a leitura da versão devolve o corpo como foi gravado.
     */
    @Test fun theOldFormatWithRouteOnThePieceReadsTheSame() {
        val old = domain.readValue<PublicationSnapshot>(beforeComposition)
        assertEquals(emptyList<PartVersion>(), old.partSheets)
        assertEquals(listOf(listOf("Corte Laser", "Pintura")), old.sheet.pieces.map(old::steps))
        val minutes = old.stageMinutes().mapValues { it.value.stripTrailingZeros().toPlainString() }
        assertEquals(mapOf("Corte Laser" to "0.4", "Pintura" to "2"), minutes)
        val materials = old.kitMaterials().map { it.names.material.value.name to it.ledger().toPlainString() }
        assertEquals(listOf("MDF 3 mm" to "0.123456"), materials)
        val at = LocalDateTime.of(2026, 12, 8, 9, 30)
        assertEquals(
            beforeComposition.dropLast(1) + ""","version":2,"publishedAt":"2026-12-08T09:30:00+00:00"}""",
            json.writeValueAsString(json.publishedVersion(beforeComposition, 2, at, null)),
        )
    }

    @Test fun actorIsLeftOutWithoutPeopleAccess() {
        val published = json.publishedVersion("""{"product":{"code":"KIT"}}""", 1, LocalDateTime.of(2026, 1, 2, 3, 4, 5), null)
        assertEquals(
            """{"product":{"code":"KIT"},"version":1,"publishedAt":"2026-01-02T03:04:05+00:00"}""",
            json.writeValueAsString(published),
        )
    }
}
