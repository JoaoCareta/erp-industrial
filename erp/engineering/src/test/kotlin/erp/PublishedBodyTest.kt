package erp

import erp.engineering.adapters.SheetJson
import erp.engineering.adapters.web.publishedVersion
import erp.engineering.domain.BundleLine
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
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
import java.util.UUID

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
     * Composição, Fase 2: a ficha do produto intermediário mora na mesma tabela, com `kind = "intermediateProduct"` no corpo. O corpo sem `kind`
     * é ficha de produto, como todos os gravados antes da composição: a leitura não acrescenta `kind` nem reescreve o corpo.
     */
    @Test fun aBodyWithoutKindIsAProductSheetAndStaysAsRecorded() {
        val at = LocalDateTime.of(2026, 12, 8, 9, 30)
        val added = ""","version":1,"publishedAt":"2026-12-08T09:30:00+00:00"}"""
        val product = json.writeValueAsString(json.publishedVersion(oldRelease, 1, at, null))
        assertEquals(oldRelease.dropLast(1) + added, product)
        assertFalse("\"kind\"" in product)
        val intermediateProduct =
            """{"intermediateProduct":{"code":"PBP"},"sheet":{"materials":[],"steps":["pintura"],"stageMinutes":{"pintura":10}},""" +
                """"materials":[],"kind":"intermediateProduct"}"""
        assertEquals(
            intermediateProduct.dropLast(1) + added,
            json.writeValueAsString(json.publishedVersion(intermediateProduct, 1, at, null)),
        )
    }

    /** O nome anterior do produto intermediário, nas versões publicadas até 28/12/2026: sai com o de hoje, e o resto fica igual. */
    @Test fun theFormerNameOfTheIntermediateProductReadsAsTheCurrentOne() {
        val material = """{"id":"${id(1)}","kind":"material","value":{"code":"PBP","name":"Placa branca pintada","isSubproduct":true}}"""
        val former = """{"subproduct":$material,"sheet":{"materials":[{"materialId":"${id(2)}","unitId":"${id(3)}","perUnit":1}],""" +
            """"steps":["Pintura"],"stageMinutes":{"Pintura":10}},"materials":[],"kind":"subproduct"}"""
        val current = former.replace(
            "{\"subproduct\":",
            "{\"intermediateProduct\":",
        ).replace("\"kind\":\"subproduct\"", "\"kind\":\"intermediateProduct\"")
        val at = LocalDateTime.of(2026, 12, 20, 9, 30)
        val added = ""","version":1,"publishedAt":"2026-12-20T09:30:00+00:00"}"""
        assertEquals(current.dropLast(1) + added, json.writeValueAsString(json.publishedVersion(former, 1, at, null)))
        val read = domain.readValue<IntermediateProductSnapshot>(former)
        assertEquals("Placa branca pintada", read.intermediateProduct.value.name)
        assertEquals(domain.readValue<IntermediateProductSnapshot>(current), read)
    }

    private val domain = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .addModule(SheetJson().sheets()).keyedEnums().build()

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
     * Composição, 4.6: o formato antigo é lido igual. Sem `partSheets`, a peça segue o roteiro da linha, com o corte dela já
     * traduzido (ADR 0023), e os materiais do kit são os do produto, com a quantidade gravada; a leitura da versão devolve o corpo como foi gravado.
     */
    @Test fun theOldFormatWithRouteOnThePieceReadsTheSame() {
        val old = domain.readValue<PublicationSnapshot>(beforeComposition)
        assertEquals(emptyList<PartVersion>(), old.partSheets)
        assertEquals(listOf(listOf("Corte Laser", "Pintura")), old.sheet.pieces.map { line -> old.steps(line).map { it.name } })
        val minutes = old.stageMinutes().mapValues { it.value.stripTrailingZeros().toPlainString() }
        assertEquals(mapOf("Corte Laser" to "0.4", "Pintura" to "2"), minutes)
        val materials = old.kitMaterials().map { it.names.material.value.name to it.ledger().toPlainString() }
        assertEquals(listOf("MDF 3 mm" to "0.123456"), materials)
        // Composição, 5.3: sem ficha de peça, nenhum material é placa do corte, e a OS segue a fração.
        assertEquals(listOf("0.123456" to 0), old.kitMaterials().map { it.looseLedger().toPlainString() to it.cuts.size })
        val at = LocalDateTime.of(2026, 12, 8, 9, 30)
        assertEquals(
            beforeComposition.dropLast(1) + ""","version":2,"publishedAt":"2026-12-08T09:30:00+00:00"}""",
            json.writeValueAsString(json.publishedVersion(beforeComposition, 2, at, null)),
        )
    }

    private fun id(n: Int) = "5b1f6c1e-0000-4000-8000-0000000000${"%02d".format(n)}"

    private fun item(id: Int, kind: String, code: String, name: String, extra: String = "") = """{"id":"${id(id)}","kind":"$kind",""" +
        """"value":{"code":"$code","name":"$name","dimension":"","active":true,$extra"isSubproduct":null}}"""

    private val wood = item(6, "category", "MAD", "Madeira", """"categoryId":null,"unitId":null,""")
    private fun material(id: Int, code: String, name: String, unit: Int) = item(
        id,
        "material",
        code,
        name,
        """"categoryId":"${id(6)}","unitId":"${id(unit)}",""",
    )
    private fun names(material: String, unit: String) = """{"material":$material,"unit":$unit,"category":$wood}"""
    private val plate = item(3, "unit", "PL", "Placa", """"categoryId":null,"unitId":null,""")
    private val gram = item(9, "unit", "G", "Grama", """"categoryId":null,"unitId":null,""")
    private val box = item(11, "unit", "CX", "Caixa", """"categoryId":null,"unitId":null,""")
    private val painted = names(material(2, "PBP", "Placa branca pintada", 3), plate)
    private val chalet = item(1, "part", "CHA", "Chalé A Branca", """"categoryId":null,"unitId":null,""")
    private val house = item(7, "part", "CAS", "Casinha Branca", """"categoryId":null,"unitId":null,""")
    private val plateInput = """{"materialId":"5b1f6c1e-0000-4000-8000-000000000002","unitId":"5b1f6c1e-0000-4000-8000-000000000003",""" +
        """"perPiece":null,"step":null,"plate":true}"""

    /**
     * O corpo da Vila Natalina 2 como a Fase 4A o grava: as linhas de peça sem roteiro, a caixa como item direto e, em
     * `partSheets`, a ficha de cada peça congelada na versão (Chalé V3: placa a 33 por placa, 0,5 g de cola, corte de 6,6 min e
     * 2 min de montagem; Casinha V1: placa a 49 por placa e corte de 9,8 min).
     */
    private val byParts =
        """{"product":${item(5, "product", "VN2", "Vila Natalina 2", """"categoryId":null,"unitId":null,""")},""" +
            """"sheet":{"pieces":[{"partId":"5b1f6c1e-0000-4000-8000-000000000001","quantity":1,"steps":[],"thicknessMm":null,""" +
            """"piecesPerPlate":null,"piecesPerCut":null,"minutesPerCut":null,"stageMinutes":{}},""" +
            """{"partId":"5b1f6c1e-0000-4000-8000-000000000007","quantity":2,"steps":[],"thicknessMm":null,"piecesPerPlate":null,""" +
            """"piecesPerCut":null,"minutesPerCut":null,"stageMinutes":{}}],""" +
            """"materials":[{"materialId":"5b1f6c1e-0000-4000-8000-000000000010",""" +
            """"unitId":"5b1f6c1e-0000-4000-8000-000000000011","quantity":1}]},"parts":[$chalet,$house],""" +
            """"materials":[${names(material(10, "CX-K", "Caixa do kit", 11), box)}],"partSheets":[{"version":3,"snapshot":{""" +
            """"part":$chalet,"sheet":{"inputs":[$plateInput,{"materialId":"5b1f6c1e-0000-4000-8000-000000000008",""" +
            """"unitId":"5b1f6c1e-0000-4000-8000-000000000009","perPiece":0.5,"step":"Montagem","plate":false}],""" +
            """"steps":["Corte Laser","Montagem"],"stageMinutes":{"Montagem":2},"thicknessMm":null,"piecesPerPlate":33,""" +
            """"minutesPerCut":6.6},"materials":[$painted,${names(material(8, "COLA", "Cola", 9), gram)}]}},{"version":1,"snapshot":{""" +
            """"part":$house,"sheet":{"inputs":[$plateInput],"steps":["Corte Laser"],"stageMinutes":{},"thicknessMm":null,""" +
            """"piecesPerPlate":49,"minutesPerCut":9.8},"materials":[$painted]}}]}"""

    /**
     * Composição, 4.6 (formato novo): o corpo gravado pela 4A fica fixado. O kit lido dele não muda quando as Fases 5 e 7
     * mexerem em `PartSheet.consumed` e `minutesPerPiece`: a placa como 1/33 + 2/49, a cola por peça e os minutos por etapa.
     */
    @Test fun theFormatByPartSheetsReadsTheSame() {
        val kit = domain.readValue<PublicationSnapshot>(byParts)
        assertEquals(listOf(3, 1), kit.partSheets.map { it.version })
        assertEquals(
            listOf(listOf("Corte Laser", "Montagem"), listOf("Corte Laser")),
            kit.sheet.pieces.map { line ->
                kit.steps(line).map { it.name }
            },
        )
        val minutes = kit.stageMinutes().mapValues { it.value.stripTrailingZeros().toPlainString() }
        assertEquals(mapOf("Corte Laser" to "0.3", "Montagem" to "2"), minutes)
        val materials = kit.kitMaterials().map { it.names.material.value.name to it.ledger().toPlainString() }
        assertEquals(listOf("Caixa do kit" to "1.000000", "Placa branca pintada" to "0.071119", "Cola" to "0.500000"), materials)
        val at = LocalDateTime.of(2026, 12, 8, 9, 30)
        assertEquals(
            byParts.dropLast(1) + ""","version":4,"publishedAt":"2026-12-08T09:30:00+00:00"}""",
            json.writeValueAsString(json.publishedVersion(byParts, 4, at, null)),
        )
    }

    /**
     * O corpo com os campos do tempo por ciclo e do rendimento: a Casinha com 49 peças por placa, de 2 em 2, e 9,8 min a cada 98
     * peças dá o mesmo kit que o bloco do laser do corpo de cima, com as mesmas placas inteiras para a OS.
     */
    @Test fun theBodyWithTheTimePerCycleAndTheYieldReadsTheSame() {
        val yieldInput = plateInput.replace(""""plate":true}""", """"plate":false,"piecesPerUnit":49,"unitsPerCycle":2}""")
        val step =
            """{"name":"Corte Laser","sectorId":"corte-laser","parameters":[{"kind":"time","name":"Tempo de corte","minutes":9.8,""" +
                """"every":98}],"cutting":true}"""
        val byFields = byParts.replace(
            """{"inputs":[$plateInput],"steps":["Corte Laser"],"stageMinutes":{},"thicknessMm":null,"piecesPerPlate":49,"minutesPerCut":9.8}""",
            """{"inputs":[$yieldInput],"steps":[$step],"stageMinutes":{},"thicknessMm":null,"piecesPerPlate":null,"minutesPerCut":null}""",
        )
        val house = domain.readValue<PublicationSnapshot>(byFields).partSheets.last().snapshot.sheet
        val time = house.steps.single().parameters.single()
        val input = house.inputs.single()
        assertEquals(listOf(98, 49, 2), listOf(time.every, input.piecesPerUnit, input.unitsPerCycle))
        val (byBlock, free) = listOf(byParts, byFields).map { domain.readValue<PublicationSnapshot>(it) }
        assertEquals(byBlock.kitMaterials(), free.kitMaterials())
        assertEquals(byBlock.sheet.pieces.map(byBlock::inputs), free.sheet.pieces.map(free::inputs))
        fun shown(kit: PublicationSnapshot) = kit.stageMinutes().mapValues { it.value.stripTrailingZeros().toPlainString() }
        assertEquals(shown(byBlock), shown(free))
        val at = LocalDateTime.of(2026, 12, 15, 9, 30)
        assertEquals(
            byFields.dropLast(1) + ""","version":5,"publishedAt":"2026-12-15T09:30:00+00:00"}""",
            json.writeValueAsString(json.publishedVersion(byFields, 5, at, null)),
        )
    }

    /**
     * O corpo que uma publicação nova grava: a marca de kit, a revisão e os produtos do kit só entram quando existem, e todo
     * outro campo sem valor vai escrito como nulo ou lista vazia, na ordem de sempre.
     */
    @Test fun theBodyIsWrittenWithoutTheKitFieldsOfAPlainProduct() {
        val product = Item(UUID.fromString(id(5)), Kind.PRODUCT, ItemInput("VN1", "Vila"))
        val line = PieceLine(UUID.fromString(id(1)), 2)
        val box = MaterialLine(UUID.fromString(id(10)), UUID.fromString(id(11)), "0.1234560".toBigDecimal())
        val written = """{"id":"${id(5)}","kind":"product","value":{"code":"VN1","name":"Vila","dimension":"","active":true,""" +
            """"categoryId":null,"unitId":null,"isIntermediateProduct":null"""
        assertEquals(
            """{"product":$written}},"sheet":{"pieces":[{"partId":"${id(1)}","quantity":2,"steps":[],"stageMinutes":{}}],""" +
                """"materials":[{"materialId":"${id(10)}","unitId":"${id(11)}","quantity":0.1234560}],"output":null,"productSteps":[]},""" +
                """"parts":[],"materials":[],"output":null,"partSheets":[]}""",
            domain.writeValueAsString(PublicationSnapshot(product, Sheet(listOf(line), listOf(box)), emptyList(), emptyList())),
        )
        val kit = product.copy(value = product.value.copy(isBundle = true), revision = 3)
        assertEquals("""$written,"isBundle":true},"revision":3}""", domain.writeValueAsString(kit))
        val sheet = Sheet(emptyList(), emptyList(), bundleLines = listOf(BundleLine(product.id, 4)))
        assertEquals(
            """{"pieces":[],"materials":[],"output":null,"productSteps":[],"bundleLines":[{"productId":"${id(5)}","quantity":4}]}""",
            domain.writeValueAsString(sheet),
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
