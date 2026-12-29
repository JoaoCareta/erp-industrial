package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.IntermediateProductSheetService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/**
 * Composição, 4.9: o Estoque mostra onde cada material é usado (produto intermediário, peça e produto) pelas fichas vigentes, e o grafo
 * de ciclos lê os mesmos insumos, inclusive os da ficha da peça congelada na versão de outro produto. Cadastros e fichas
 * nascem dentro da transação do teste (`by lazy`), e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UsedInFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val intermediateProducts: IntermediateProductSheetService,
    val parts: PartSheetService,
    val sheets: SheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val code = UUID.randomUUID().toString().take(8)
    private val author = Actor("teste", "Engenharia")

    private fun item(kind: Kind, name: String, unit: Item? = null, intermediateProduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input =
            ItemInput(
                "$name-$code",
                name,
                "contagem",
                categoryId = family?.id,
                unitId = unit?.id,
                isIntermediateProduct = intermediateProduct,
            )
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val village by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }

    private fun read(path: String): JsonNode {
        val response = mvc.get("/api/units/eduk/stock/$path") { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun publishPart(part: Item, sheet: PartSheet) {
        val draft = parts.create(group, part.id, sheet)
        parts.publish(group, part.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun publish(product: Item, sheet: Sheet): Int {
        val draft = sheets.create(group, product.id, sheet)
        return sheets.publish(group, product.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    /** "Usado em" de [material]: o tipo e o nome de quem o usa, na ordem da tela. */
    private fun usedIn(material: Item): List<Pair<String, String>> = read("materials").single { it["id"].stringValue() == "${material.id}" }
        .get("usedIn").values().map { it["kind"].stringValue() to it["name"].stringValue() }

    /**
     * O plano: a placa pintada (produto intermediário) é feita de placa crua e tinta; o Chalé, da placa pintada; a Vila, do Chalé e da
     * caixa direta. Cada material lista quem o usa na ficha vigente: o produto intermediário, a peça e o produto, que conta também os
     * insumos das peças congeladas na versão dele. A peça desativada sai da lista; a versão do produto, não.
     */
    @Test fun eachMaterialListsTheIntermediateProductsPartsAndProductsThatUseIt() {
        val made = IntermediateProductSheet(
            listOf(
                IntermediateProductMaterial(raw.id, plate.id, BigDecimal.ONE),
                IntermediateProductMaterial(paint.id, liter.id, "0.15".toBigDecimal()),
            ),
            listOf(RouteStep("Pintura")),
        )
        val draft = intermediateProducts.create(group, painted.id, made)
        intermediateProducts.publish(group, painted.id, draft.id, draft.revision, author, PlantId("eduk"))
        publishPart(chalet, cutPart(painted, 33))
        publish(village, Sheet(listOf(PieceLine(chalet.id, 1)), listOf(MaterialLine(carton.id, box.id, BigDecimal.ONE))))
        val intermediateProduct = "intermediateProduct" to "Placa branca pintada"
        assertEquals(listOf(intermediateProduct), usedIn(raw))
        assertEquals(listOf(intermediateProduct), usedIn(paint))
        assertEquals(listOf("part" to "Chalé A Branca", "product" to "Vila Natalina 2"), usedIn(painted))
        assertEquals(listOf("product" to "Vila Natalina 2"), usedIn(carton))
        assertEquals(
            listOf("${painted.id}"),
            read("products/${village.id}")["intermediateProducts"].values().map {
                it["id"].stringValue()
            },
        )
        catalog.save(group, Kind.PART, chalet.value.copy(active = false), chalet.id)
        assertEquals(listOf("product" to "Vila Natalina 2"), usedIn(painted))
    }

    /**
     * O ciclo que passa pela ficha da peça de outro produto é recusado: Q é feito da peça T, que consome X, e produz Y; P
     * consome Y e quer produzir X. Sem os insumos das peças no grafo, P publicaria e a OS de um geraria o material do outro.
     */
    @Test fun aCycleThroughThePartSheetOfAnotherProductIsRefused() {
        val (made, other) = listOf("Placa X", "Placa Y").map { item(Kind.MATERIAL, it, plate) }
        val (cut, glued) = listOf("Peça T", "Peça U").map { item(Kind.PART, it) }
        publishPart(cut, PartSheet(listOf(PartInput(made.id, plate.id, BigDecimal.ONE)), listOf(RouteStep("Corte"))))
        publishPart(glued, PartSheet(listOf(PartInput(raw.id, plate.id, BigDecimal.ONE)), listOf(RouteStep("Colagem", "montagem"))))
        val (first, second) = listOf("Produto Q", "Produto P").map { item(Kind.PRODUCT, it) }
        publish(first, Sheet(listOf(PieceLine(cut.id, 1)), emptyList(), StockOutput(other.id, plate.id)))
        val consuming = listOf(MaterialLine(other.id, plate.id, BigDecimal.ONE))
        val closing = Sheet(listOf(PieceLine(glued.id, 1)), consuming, StockOutput(made.id, plate.id))
        val refused = assertThrows<DomainError.Conflict> { publish(second, closing) }
        assertEquals("A ficha forma um ciclo com outra ficha publicada", refused.message)
    }
}
