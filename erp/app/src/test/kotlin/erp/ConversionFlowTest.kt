package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

private const val MISSING = "Mande a ficha de cada peça com roteiro na linha que não tem ficha publicada, e só de peças com roteiro"

/**
 * Composição, 4.7: a conversão assistida lê a proposta do produto no formato antigo e, com o clique, cria os rascunhos da
 * ficha de cada peça e do produto. Nada é publicado e a versão publicada fica como foi gravada. Cadastros e fichas nascem
 * dentro da transação do teste (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ConversionFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
    val sheets: SheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val issuer = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(issuer) }
    private val leader = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000001").issuer(issuer) }
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val board by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val house by lazy { item(Kind.PART, "Casinha") }
    private val village by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val castle by lazy { item(Kind.PRODUCT, "Castelo") }

    /** A linha de uma ficha publicada antes da composição, com o corte como a leitura o traduz (ADR 0023). */
    private fun line(part: Item, quantity: Int, steps: List<String>, perPlate: Int, minutes: Map<String, Int> = emptyMap()) =
        LegacyCut(piecesPerPlate = perPlate, minutesPerCut = "6.6".toBigDecimal()).line(
            PieceLine(part.id, quantity, steps.map(::RouteStep), minutes.mapValues { it.value.toBigDecimal() }),
        )

    private fun publish(product: Item, sheet: Sheet): Int {
        val draft = sheets.create(group, product.id, sheet)
        return sheets.publish(group, product.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    private fun send(path: String, body: Any? = null, person: RequestPostProcessor = admin): Pair<Int, String> {
        val response = if (body == null) {
            mvc.get("/api/units/eduk/$path") { with(person) }
        } else {
            mvc.post("/api/units/eduk/$path") {
                with(person)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        return response.status to response.contentAsString
    }

    private fun ok(path: String, body: Any? = null): JsonNode {
        val (status, content) = send(path, body)
        assertEquals(200, status, content)
        return json.readTree(content)
    }

    private fun refused(path: String, body: Any, status: Int, message: String) {
        val (code, content) = send(path, body)
        assertEquals(status, code, content)
        assertEquals(Text.sentence(message), json.readTree(content)["error"].stringValue())
    }

    private fun publishedBody(product: Item, version: Int) = sheets.version(group, product.id, version).body

    /**
     * A Vila tem o Chalé (3 por kit, com montagem) e a Casinha com roteiro na linha, e a placa e a caixa como itens diretos; o
     * Castelo tem o Chalé com outro roteiro. A proposta mostra o Chalé dos dois lados e a Casinha sem alternativa; com o clique,
     * a placa vai para as peças, a caixa fica direta e nascem três rascunhos, sem nenhuma versão nova.
     */
    @Test fun theConversionProposesAndThenCreatesOnlyDrafts() {
        val montage = mapOf("Montagem" to 2)
        val villageSheet = Sheet(
            listOf(line(chalet, 3, listOf("Corte Laser", "Montagem"), 33, montage), line(house, 2, listOf("Corte Laser"), 49)),
            listOf(MaterialLine(board.id, plate.id, "0.1".toBigDecimal()), MaterialLine(carton.id, box.id, BigDecimal.ONE)),
        )
        publish(village, villageSheet)
        publish(castle, Sheet(listOf(line(chalet, 1, listOf("Corte Laser", "Pintura"), 33, mapOf("Pintura" to 5))), emptyList()))
        val recorded = publishedBody(village, 1)
        val proposal = ok("products/${village.id}/conversion")
        assertEquals(1, proposal["version"].intValue())
        val (first, second) = proposal["parts"].values().toList()
        assertEquals(listOf("Chalé A Branca", "Casinha"), listOf(first["name"].stringValue(), second["name"].stringValue()))
        assertEquals("0.67", first["sheet"]["stageMinutes"]["Montagem"].decimalValue().toPlainString())
        assertEquals(listOf("Castelo"), first["alternatives"].values().map { it["productName"].stringValue() })
        assertEquals(0, second["alternatives"].size())
        assertEquals(listOf("Placa branca pintada", "Caixa"), proposal["materials"].values().map { it["name"].stringValue() })

        val chaletSheet = json.treeToValue(first["sheet"], PartSheet::class.java)
        val houseSheet = json.treeToValue(second["sheet"], PartSheet::class.java)
        val boardInput = listOf(yieldInput(board, 33))
        val request = mapOf(
            "version" to 1,
            "parts" to mapOf(chalet.id to chaletSheet.copy(inputs = boardInput), house.id to houseSheet.copy(inputs = boardInput)),
            "direct" to listOf(carton.id),
        )
        refused(
            "products/${village.id}/conversion",
            request + ("direct" to emptyList<UUID>()),
            400,
            "Distribua Caixa nos insumos de alguma peça ou mantenha como item direto",
        )
        refused("products/${village.id}/conversion", request + ("version" to 2), 404, "Versão publicada ausente")
        // ADR 0016: a ficha da peça que a pessoa manda na conversão tem no máximo duas casas.
        val precise = chaletSheet.copy(inputs = boardInput, stageMinutes = mapOf("Montagem" to "2.125".toBigDecimal()))
        val typed = mapOf(chalet.id to precise, house.id to houseSheet)
        refused("products/${village.id}/conversion", request + ("parts" to typed), 400, "Informe no máximo 2 casas decimais")
        assertEquals(403, send("products/${village.id}/conversion", request, leader).first)
        val drafts = ok("products/${village.id}/conversion", request)

        assertEquals("[1]", ok("products/${village.id}/versions").toString())
        assertEquals(recorded, publishedBody(village, 1))
        val product = checkNotNull(sheets.openDraft(group, village.id).draft)
        assertEquals(drafts["productDraft"].stringValue(), product.id.toString())
        assertEquals(Sheet(listOf(PieceLine(chalet.id, 3), PieceLine(house.id, 2)), listOf(villageSheet.materials[1])), product.sheet)
        val chaletDraft = checkNotNull(parts.openDraft(group, chalet.id).draft)
        assertEquals(drafts["partDrafts"][chalet.id.toString()].stringValue(), chaletDraft.id.toString())
        assertEquals(chaletSheet.copy(inputs = boardInput), chaletDraft.sheet)
        assertEquals(emptyList<Int>(), parts.versions(group, chalet.id))
        val nothing = mapOf("version" to 1, "parts" to emptyMap<UUID, PartSheet>(), "direct" to emptyList<UUID>())
        refused("products/${village.id}/conversion", nothing, 400, MISSING)
        publish(village, villageSheet)
        refused("products/${village.id}/conversion", request, 409, "A versão 1 não é mais a última do produto; recarregue a ficha")
    }

    /**
     * Correção 1: convertida a Vila e publicada a ficha do Chalé, a conversão do Castelo oferece a ficha publicada do Chalé e,
     * escolhida, aponta a linha para ela sem criar rascunho do Chalé; a ficha publicada da peça fica a mesma.
     */
    @Test fun aPublishedPartSheetIsChosenWithoutANewDraftOfThePart() {
        val boardInput = listOf(yieldInput(board, 33))
        publish(village, Sheet(listOf(line(chalet, 3, listOf("Corte Laser", "Montagem"), 33, mapOf("Montagem" to 2))), emptyList()))
        publish(castle, Sheet(listOf(line(chalet, 1, listOf("Corte Laser", "Pintura"), 33, mapOf("Pintura" to 5))), emptyList()))
        val first = ok("products/${village.id}/conversion")["parts"][0]
        assertEquals(true, first["published"].isNull)
        val chaletSheet = json.treeToValue(first["sheet"], PartSheet::class.java).copy(inputs = boardInput)
        val drafts = ok(
            "products/${village.id}/conversion",
            mapOf(
                "version" to 1,
                "parts" to mapOf(chalet.id to chaletSheet),
                "direct" to emptyList<UUID>(),
            ),
        )
        val draft = checkNotNull(parts.openDraft(group, chalet.id).draft)
        assertEquals(drafts["partDrafts"][chalet.id.toString()].stringValue(), draft.id.toString())
        parts.publish(group, chalet.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))

        val proposal = ok("products/${castle.id}/conversion")["parts"][0]
        assertEquals(1, proposal["published"]["version"].intValue())
        assertEquals(chaletSheet, json.treeToValue(proposal["published"]["sheet"], PartSheet::class.java))
        val converted = ok(
            "products/${castle.id}/conversion",
            mapOf(
                "version" to 1,
                "parts" to emptyMap<UUID, PartSheet>(),
                "direct" to emptyList<UUID>(),
            ),
        )
        assertEquals(0, converted["partDrafts"].size())
        assertEquals(null, parts.openDraft(group, chalet.id).draft)
        assertEquals(listOf(1), parts.versions(group, chalet.id))
        assertEquals(Sheet(listOf(PieceLine(chalet.id, 1)), emptyList()), checkNotNull(sheets.openDraft(group, castle.id).draft).sheet)
    }

    /** O produto sem versão publicada não tem o que converter. */
    @Test fun aProductWithoutPublishedVersionHasNothingToConvert() {
        val (status, content) = send("products/${village.id}/conversion")
        assertEquals(404, status, content)
    }
}
