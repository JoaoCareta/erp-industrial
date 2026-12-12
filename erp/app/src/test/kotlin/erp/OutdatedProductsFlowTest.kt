package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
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

/**
 * Composição, 4.5: republicada a ficha da peça, a tela dela lista os produtos ativos cuja última versão congela a anterior, e
 * "Publicar nova versão" publica a mesma ficha do produto pelo caminho de sempre, congelando a ficha de hoje. Cadastros e
 * fichas nascem dentro da transação do teste (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class OutdatedProductsFlowTest @Autowired constructor(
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
    private val author = Actor("teste", "Engenharia")

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val board by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val door by lazy { item(Kind.PART, "Porta") }

    private fun publishPart(part: Item, perPiece: String) {
        val draft = parts.create(
            group,
            part.id,
            PartSheet(listOf(PartInput(board.id, plate.id, perPiece.toBigDecimal())), listOf(RouteStep("Corte"))),
        )
        parts.publish(group, part.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun product(name: String, part: Item): Item = item(Kind.PRODUCT, name).also {
        val draft = sheets.create(group, it.id, Sheet(listOf(PieceLine(part.id, 2)), emptyList()))
        sheets.publish(group, it.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun outdated(): List<String> = read("parts/${chalet.id}/outdated-products").values().map {
        "${it["name"].stringValue()} V${it["version"].intValue()} usa a V${it["partVersion"].intValue()}"
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get("/api/units/eduk/$path") { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun republish(product: Item, version: Int, status: Int, person: RequestPostProcessor = admin): String {
        val response = mvc.post("/api/units/eduk/products/${product.id}/versions/$version/republication") { with(person) }
            .andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return response.contentAsString
    }

    @Test fun aRepublishedPartListsTheProductsThatFreezeTheOldSheetUntilEachIsRepublished() {
        publishPart(chalet, "0.1")
        publishPart(door, "0.2")
        val village = product("Vila Natalina 2", chalet)
        val house = product("Casinha", chalet)
        product("Portal", door)
        val inactive = product("Antigo", chalet)
        catalog.save(group, Kind.PRODUCT, inactive.value.copy(active = false), inactive.id)
        assertEquals(emptyList<String>(), outdated())
        publishPart(chalet, "0.3")
        assertEquals(listOf("Casinha V1 usa a V1", "Vila Natalina 2 V1 usa a V1"), outdated())
        assertEquals("2", republish(village, 1, 200))
        assertEquals(listOf("Casinha V1 usa a V1"), outdated())
        val kit = sheets.version(group, village.id, 2).snapshot
        assertEquals(listOf(2), kit.partSheets.map { it.version })
        assertEquals(BigDecimal("0.6"), kit.kitMaterials().single().perKit.stripTrailingZeros())
        assertEquals(1, sheets.version(group, village.id, 1).snapshot.partSheets.single().version)
        val stale = republish(village, 1, 409)
        assertEquals("A versão 1 não é mais a última do produto; recarregue a ficha.", json.readTree(stale)["error"].stringValue())
        republish(house, 9, 404)
        republish(house, 1, 403, leader)
        assertEquals(listOf("Casinha V1 usa a V1"), outdated())
    }
}
