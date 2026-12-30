package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedBundleLine
import erp.engineering.application.CatalogService
import erp.engineering.domain.BundleLine
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** Kit de produtos (ADR 0028): o kit é um produto marcado, com ficha de produtos acabados, matérias-primas e etapas. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BundleSheetFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val production: ProductionCatalog,
    val db: JdbcTemplate,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val code = UUID.randomUUID().toString().take(8)

    private fun send(request: MockHttpServletRequestDsl, body: Any) {
        request.with(admin)
        request.contentType = MediaType.APPLICATION_JSON
        request.content = json.writeValueAsString(body)
    }
    private fun post(path: String, body: Any) = mvc.post(path) { send(this, body) }.andReturn().response
    private fun put(path: String, body: Any) = mvc.put(path) { send(this, body) }.andReturn().response
    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }
    private fun refused(response: MockHttpServletResponse, status: Int, message: String) {
        assertEquals(status, response.status, response.contentAsString)
        assertEquals(Text.sentence(message), json.readTree(response.contentAsString)["error"].stringValue())
    }
    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    /** Decisão 1 do plano: o kit é cadastrado como produto marcado; editar sem a marca a mantém, e só produto vira kit. */
    @Test fun aBundleIsAProductMarkedAsKit() {
        val created = ok(post("$units/catalog/product", mapOf("code" to "KIT-$code", "name" to "Kit Ninja", "isBundle" to true)))
        assertTrue(created["value"]["isBundle"].booleanValue())
        val path = "$units/catalog/product/${created["id"].stringValue()}"
        val renamed = mapOf("code" to "KIT-$code", "name" to "Kit Ninja 2")
        assertTrue(ok(put(path, renamed + ("revision" to created["revision"])))["value"]["isBundle"].booleanValue())
        val listed = read("$units/catalog/product").values().single { it["id"] == created["id"] }
        assertEquals("Kit Ninja 2", listed["value"]["name"].stringValue())
        assertTrue(listed["value"]["isBundle"].booleanValue())
        val unmarked = renamed + mapOf("isBundle" to false, "revision" to listed["revision"])
        assertFalse(ok(put(path, unmarked))["value"]["isBundle"].booleanValue())
        refused(
            post("$units/catalog/part", mapOf("code" to "P-$code", "name" to "Peça", "isBundle" to true)),
            400,
            "Somente produtos podem ser kits",
        )
        val part = ok(post("$units/catalog/part", mapOf("code" to "P-$code", "name" to "Peça")))
        assertFalse(part["value"].has("isBundle"))
    }

    private fun item(kind: Kind, name: String, unit: Item? = null, bundle: Boolean? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, if (unit == null) "contagem" else "", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, input.copy(isBundle = bundle), null)
    }

    // Os cadastros nascem dentro da transação de cada teste (`by lazy`), e o rollback os leva embora.
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val star by lazy { item(Kind.PART, "Estrela") }
    private val bandana by lazy { item(Kind.PRODUCT, "Bandana") }
    private val shuriken by lazy { item(Kind.PRODUCT, "Shuriken") }
    private val ninja by lazy { item(Kind.PRODUCT, "Kit Ninja", bundle = true) }

    /** A ficha do Kit Ninja: 1 Bandana, 2 Shurikens e a caixa, embalados na etapa Embalagem. */
    private fun kit(vararg lines: BundleLine = arrayOf(BundleLine(bandana.id, 1), BundleLine(shuriken.id, 2))) = Sheet(
        emptyList(),
        listOf(MaterialLine(carton.id, box.id, "1".toBigDecimal())),
        productSteps = listOf(RouteStep("Embalagem", "montagem")),
        bundleLines = lines.toList(),
    )

    /** O Shuriken no formato antigo, com o roteiro na linha: a peça não precisa de ficha própria. */
    private fun cut(output: StockOutput? = null) =
        Sheet(listOf(PieceLine(star.id, 1, listOf(RouteStep("Corte", "corte")))), emptyList(), output)

    private fun drafting(product: Item, sheet: Sheet) = post("$units/products/${product.id}/drafts", sheet)
    private fun publishing(product: Item, sheet: Sheet): MockHttpServletResponse {
        val draft = ok(drafting(product, sheet))["id"].stringValue()
        return post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1))
    }
    private fun publish(product: Item, sheet: Sheet): Int = ok(publishing(product, sheet)).intValue()
    private fun body(product: Item, version: Int) =
        json.readTree(db.one("select body from publication where product_id=? and version=?", String::class.java, product.id, version))

    /**
     * Achado 3 do manual (decisão de 22/12/2026): o rascunho do kit grava com um produto sem ficha publicada, mas a publicação
     * recusa pelo nome dele e volta a valer quando a ficha dele é publicada.
     */
    @Test fun aProductWithoutPublishedSheetRefusesTheBundlePublication() {
        publish(shuriken, cut())
        val draft = ok(drafting(ninja, kit()))["id"].stringValue()
        val publication = { post("$units/products/${ninja.id}/drafts/$draft/publication", mapOf("revision" to 1)) }
        refused(publication(), 409, "Publique a ficha do produto Bandana antes de publicar o kit")
        assertEquals(emptyList<Any>(), read("$units/products/${ninja.id}/versions").values().toList())
        val sheet = publish(bandana, cut())
        assertEquals(1, ok(publication()).intValue())
        // A única ficha publicada de um produto do kit também não se exclui.
        assertEquals(409, mvc.delete("$units/products/${bandana.id}/versions/$sheet") { with(admin) }.andReturn().response.status)
    }

    /**
     * Decisão 1 do plano: a ficha do kit leva produtos com ficha publicada; a Produção lê os produtos com a quantidade por
     * unidade, e a ficha de produto comum não muda de corpo.
     */
    @Test fun aBundleSheetIsPublishedAndProductionReadsItsProducts() {
        publish(bandana, cut())
        val cutVersion = publish(shuriken, cut())
        assertFalse(body(shuriken, cutVersion).has("bundled"))
        assertFalse(body(shuriken, cutVersion)["sheet"].has("bundleLines"))
        val version = publish(ninja, kit())
        val sheet = production.sheet(group, ninja.id, version)
        assertEquals(
            listOf(
                PublishedBundleLine(bandana.id, bandana.value.code, "Bandana", 1),
                PublishedBundleLine(shuriken.id, shuriken.value.code, "Shuriken", 2),
            ),
            sheet.bundleLines,
        )
        assertEquals(emptyList<Any>(), sheet.pieces)
        assertEquals(listOf("Embalagem"), sheet.steps())
        assertEquals(listOf("Caixa"), sheet.materials.map { it.name })
        assertEquals(listOf("Bandana", "Shuriken"), body(ninja, version)["bundled"].values().map { it["value"]["name"].stringValue() })
        assertEquals(emptyList<Any>(), production.sheet(group, shuriken.id, cutVersion).bundleLines)
        val usedIn = read("$units/stock/materials").values().single { it["id"].stringValue() == carton.id.toString() }["usedIn"]
        assertEquals(listOf("bundle Kit Ninja"), usedIn.values().map { it["kind"].stringValue() + " " + it["name"].stringValue() })
    }

    /** O corpo da edição de [product] com a descrição [name], sobre a revisão em que ele foi lido. */
    private fun edited(product: Item, name: String) = mapOf("code" to product.value.code, "name" to name, "revision" to product.revision)

    /** Decisão 4 do plano e Review Focus 5: com ficha publicada, nem o produto vira kit nem o kit volta a produto. */
    @Test fun aPublishedProductOrBundleKeepsWhatItIs() {
        publish(shuriken, cut())
        publish(ninja, kit(BundleLine(shuriken.id, 2)))
        val message = "Este produto já tem ficha publicada: para trocar entre produto e kit, cadastre outro item"
        val shurikenPath = "$units/catalog/product/${shuriken.id}"
        refused(put(shurikenPath, edited(shuriken, "Shuriken") + ("isBundle" to true)), 409, message)
        refused(put("$units/catalog/product/${ninja.id}", edited(ninja, "Kit") + ("isBundle" to false)), 409, message)
        val draft = ok(drafting(ninja, kit()))["id"].stringValue()
        ok(put("$units/catalog/product/${bandana.id}", edited(bandana, "Bandana") + ("isBundle" to true)))
        refused(
            post("$units/products/${ninja.id}/drafts/$draft/publication", mapOf("revision" to 1)),
            400,
            "Produto 1: um kit não entra em outro kit",
        )
    }

    /** O kit leva produto acabado: o que vai para um intermediário, inativo ou kit fica de fora; a ficha do kit não leva peça. */
    @Test fun aBundleTakesOnlyFinishedProducts() {
        val plate = item(Kind.MATERIAL, "Placa", box)
        publish(shuriken, cut(StockOutput(plate.id, box.id)))
        refused(drafting(ninja, kit()), 409, "Shuriken vai para um intermediário, não para o estoque de acabados")
        refused(drafting(ninja, kit(BundleLine(ninja.id, 1))), 400, "Produto 1: um kit não entra em outro kit")
        refused(drafting(ninja, kit().copy(pieces = cut().pieces)), 400, "A ficha do kit leva produtos, não peças")
        refused(drafting(ninja, kit().copy(productSteps = emptyList())), 400, "Inclua uma etapa no roteiro do kit")
        refused(drafting(bandana, kit()), 400, "Só a ficha do kit leva produtos")
        ok(put("$units/catalog/product/${bandana.id}", edited(bandana, "Bandana") + ("active" to false)))
        refused(drafting(ninja, kit(BundleLine(bandana.id, 1))), 400, "Cadastro inativo: ${bandana.value.code}")
    }

    private fun price(material: Item, unitPrice: String) =
        ok(put("$units/purchases/prices/${material.id}", mapOf("unitId" to material.value.unitId, "unitPrice" to unitPrice)))
    private fun cost(item: Item): JsonNode = read("$units/costs/items/${item.id}?method=last")["cost"]
    private fun steel(kg: Item, perUnit: String) = MaterialLine(item(Kind.MATERIAL, "Aço $perUnit", kg).id, kg.id, perUnit.toBigDecimal())

    /**
     * Custo do kit (decisão 9 do spec): a soma do custo da última ficha de cada produto × a quantidade por unidade, mais a caixa e
     * as etapas. No rascunho, a Bandana sem ficha deixa o kit indeterminado e diz qual falta; a simulação da versão dá a mesma soma.
     */
    @Test fun aBundleCostsItsProductsAndPackaging() {
        val kg = item(Kind.UNIT, "KG")
        val (forShuriken, forBandana) = steel(kg, "1") to steel(kg, "0.5")
        listOf(forShuriken, forBandana).forEach { line ->
            ok(put("$units/purchases/prices/${line.materialId}", mapOf("unitId" to line.unitId, "unitPrice" to "2")))
        }
        price(carton, "1.50")
        publish(shuriken, cut().copy(materials = listOf(forShuriken)))
        val draft = ok(drafting(ninja, kit()))["id"].stringValue()
        val open = read("$units/costs/items/${ninja.id}?method=last&draft=$draft")["cost"]
        assertTrue(open["total"].isNull)
        assertEquals(listOf("sheet" to "Bandana"), open["missing"].values().map { it["gap"].stringValue() to it["name"].stringValue() })
        publish(bandana, cut().copy(materials = listOf(forBandana)))
        val version = ok(post("$units/products/${ninja.id}/drafts/$draft/publication", mapOf("revision" to 1))).intValue()
        val priced = cost(ninja)
        assertEquals(
            listOf("5.00", "1.50", "0.00", "6.50"),
            listOf("products", "materials", "labor", "total").map {
                priced[it].stringValue()
            },
        )
        assertEquals(listOf("Bandana", "Shuriken", "Caixa"), priced["inputs"].values().map { it["name"].stringValue() })
        assertEquals(listOf("1.00", "4.00", "1.50"), priced["inputs"].values().map { it["amount"].stringValue() })
        assertEquals("0.00", cost(shuriken)["products"].stringValue())
        val estimate = mapOf("method" to "last", "stages" to listOf(mapOf("name" to "Embalagem", "rate" to "60")), "external" to "0")
        val quote = ok(post("$units/costs/products/${ninja.id}/versions/$version/simulation", estimate))
        assertEquals(listOf("Bandana", "Shuriken", "Caixa"), quote["materials"].values().map { it["name"].stringValue() })
        assertEquals(listOf(true, true, false), quote["materials"].values().map { it["calculated"].booleanValue() })
        assertEquals("6.50", quote["materialTotal"].stringValue())
    }
}
