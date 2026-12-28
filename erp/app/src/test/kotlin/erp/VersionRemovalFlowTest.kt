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
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/** Excluir versão da ficha e cadastro publicado sem uso (ADR 0020), na fábrica eduk semeada. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class VersionRemovalFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val db: JdbcTemplate,
    val catalog: CatalogService,
    val sheets: SheetService,
    val parts: PartSheetService,
    val intermediateProducts: IntermediateProductSheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val issuer = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(issuer) }
    private val leader = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000001").issuer(issuer) }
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
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa pintada", plate, intermediateProduct = true) }
    private val support by lazy { item(Kind.PART, "Suporte") }
    private val village by lazy { item(Kind.PRODUCT, "Vila") }

    private fun ask(method: HttpMethod, path: String, status: Int, body: Any? = null, person: RequestPostProcessor = admin): JsonNode {
        val response = mvc.request(method, "/api/units/eduk/$path") {
            with(person)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun get(path: String) = ask(HttpMethod.GET, path, 200)
    private fun put(path: String, body: Any? = null) = ask(HttpMethod.PUT, path, 200, body)
    private fun remove(path: String, status: Int = 204, person: RequestPostProcessor = admin) =
        ask(HttpMethod.DELETE, path, status, null, person)
    private fun refusal(path: String, status: Int = 409) = remove(path, status)["error"].stringValue()

    /** A ficha da vila no formato antigo, com o roteiro da peça na linha: [perKit] suportes por kit. */
    private fun publishVillage(perKit: Int): Int {
        val steps = listOf(RouteStep("Corte"), RouteStep("Montagem"))
        val line = PieceLine(support.id, perKit, steps, stageMinutes = steps.associate { it.name to BigDecimal.ONE })
        val draft = sheets.create(group, village.id, Sheet(listOf(line), emptyList()))
        return sheets.publish(group, village.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun publishSupport(perPiece: String): Int {
        val sheet = PartSheet(listOf(PartInput(painted.id, plate.id, perPiece.toBigDecimal())), listOf(RouteStep("Corte")))
        val draft = parts.create(group, support.id, sheet)
        return parts.publish(group, support.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun publishPainted(perUnit: String): Int = publishIntermediateProduct(painted, raw, perUnit)

    /** Publica a ficha de [intermediateProduct], feita só de [input]. */
    private fun publishIntermediateProduct(intermediateProduct: Item, input: Item, perUnit: String = "1"): Int {
        val sheet =
            IntermediateProductSheet(
                listOf(IntermediateProductMaterial(input.id, plate.id, perUnit.toBigDecimal())),
                listOf(RouteStep("Pintura")),
            )
        val draft = intermediateProducts.create(group, intermediateProduct.id, sheet)
        return intermediateProducts.publish(group, intermediateProduct.id, draft.id, draft.revision, author, PlantId("eduk"))
    }

    private fun order(version: Int): String = "production-orders/${UUID.randomUUID()}".also {
        put(it, mapOf("productId" to village.id, "version" to version, "quantity" to 2))
    }

    /** As versões de [owner] numa lista de produtos publicados: Nova OS, Custos ou Planejamento. */
    private fun offered(path: String, owner: Item = village) =
        get(path).values().filter { it["productId"].stringValue() == owner.id.toString() }.map { it["version"].intValue() }

    private fun count(table: String, owner: Item = village) =
        db.one("select count(*) from $table where product_id=?", Int::class.java, owner.id)

    private val versions by lazy { "products/${village.id}/versions" }

    /** Sem OS, a versão e o rascunho dela saem do banco; o número não volta e nada fica "em edição". */
    @Test fun aVersionWithoutOrdersLeavesTheDatabaseAndItsNumberDoesNotReturn() {
        repeat(3) { assertEquals(it + 1, publishVillage(it + 1)) }
        remove("$versions/3")
        assertEquals("[1,2]", get(versions).toString())
        for (list in listOf("production-orders/products", "costs/products", "planning/products")) assertEquals(listOf(2, 1), offered(list))
        assertEquals(listOf(2, 2, 1), listOf("publication", "draft", "removed_publication").map { count(it) })
        assertTrue(get("products/${village.id}/draft")["draft"].isNull)
        ask(HttpMethod.GET, "$versions/3", 404)
        remove("$versions/3")
        assertEquals("Versão publicada ausente.", refusal("$versions/9", 404))
        assertEquals(4, publishVillage(4))
        assertEquals("[1,2,4]", get(versions).toString())
    }

    /** A versão usada por OS some das listas e fica guardada: a OS criada com ela segue a vida inteira, e a nova é recusada. */
    @Test fun anOrderKeepsItsRemovedVersionFromReleaseToClosure() {
        publishVillage(1)
        publishVillage(3)
        val order = order(2)
        remove("$versions/2")
        assertEquals("[1]", get(versions).toString())
        assertEquals(listOf(1), offered("production-orders/products"))
        assertEquals(listOf(1), offered("planning/products"))
        assertEquals(2, count("publication"))
        val refused = ask(
            HttpMethod.PUT,
            "production-orders/${UUID.randomUUID()}",
            409,
            mapOf(
                "productId" to village.id,
                "version" to 2,
                "quantity" to 1,
            ),
        )
        val gone = "A V2 desta ficha foi excluída. Escolha outra versão."
        assertEquals(gone, refused["error"].stringValue())
        // A ficha aberta antes da exclusão em outra tela também não a consulta mais.
        assertEquals(gone, ask(HttpMethod.GET, "$versions/2", 409)["error"].stringValue())
        // Repetir a criação devolve a OS que já existe.
        put(order, mapOf("productId" to village.id, "version" to 2, "quantity" to 2))
        assertEquals(6, get(order)["pieces"][0]["perKit"].intValue() * 2)
        put("$order/release")
        // A OS liberada separa e devolve peças no Planejamento, então a versão dela volta à lista, marcada, até o encerramento.
        assertEquals(listOf(2, 1), offered("planning/products"))
        val planned = get("planning/products").values().filter { it["productId"].stringValue() == village.id.toString() }
        assertEquals(listOf(true, false), planned.map { it["removed"].booleanValue() })
        assertEquals(1, get("planning/products/${village.id}/versions/2/orders").size())
        assertEquals(3, get("planning/products/${village.id}/versions/2/capacity")["parts"][0]["perKit"].intValue())
        put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 6, TOOK))
        put("$order/closure", mapOf("reason" to "Fim da temporada"))
        assertEquals(listOf(1), offered("planning/products"))
        assertEquals("closed", get(order)["status"].stringValue())
    }

    /** Excluída a versão mais nova da peça, a anterior volta a valer, e o produto que congelou a excluída pede nova versão. */
    @Test fun removingTheNewestPartVersionMakesThePreviousCurrent() {
        publishPainted("1")
        publishSupport("0.1")
        publishSupport("0.5")
        val draft = sheets.create(group, village.id, Sheet(listOf(PieceLine(support.id, 1)), emptyList()))
        sheets.publish(group, village.id, draft.id, draft.revision, author, PlantId("eduk"))
        assertEquals(0, get("parts/${support.id}/outdated-products").size())
        remove("parts/${support.id}/versions/2")
        assertEquals("[1]", get("parts/${support.id}/versions").toString())
        val outdated = get("parts/${support.id}/outdated-products")[0]
        assertEquals(listOf(1, 2), listOf(outdated["version"].intValue(), outdated["partVersion"].intValue()))
        ask(HttpMethod.POST, "products/${village.id}/versions/1/republication", 200)
        val frozen = listOf(1, 2).map { sheets.version(group, village.id, it).snapshot.partSheets.single().version }
        assertEquals(listOf(2, 1), frozen)
    }

    /** A única versão de uma peça ou produto intermediário citado em outra ficha fica; a ficha que ninguém cita pode ficar sem versão. */
    @Test fun theOnlyVersionUsedInAnotherSheetStays() {
        publishPainted("1")
        publishSupport("0.1")
        val only = "Esta é a única versão da ficha de ${painted.value.code}, usada em outras fichas ou em versões guardadas para as OS. " +
            "Publique outra antes de excluir esta."
        assertEquals(only, refusal("intermediate-products/${painted.id}/versions/1"))
        assertEquals(2, publishPainted("2"))
        remove("intermediate-products/${painted.id}/versions/1")
        assertEquals("[2]", get("intermediate-products/${painted.id}/versions").toString())
        assertEquals(listOf(2), offered("production-orders/products", painted))
        remove("parts/${support.id}/versions/1")
        assertEquals("[]", get("parts/${support.id}/versions").toString())
        assertEquals(2, publishSupport("0.2"))
    }

    /**
     * ADR 0027: a V1 da placa pintada é feita da placa crua, que virou produto intermediário feito da pintada enquanto a V2 valia; excluir a V2
     * traria a V1 de volta e fecharia o ciclo. O produto intermediário que voltou a matéria-prima guarda a ficha, e nenhuma versão dela sai.
     */
    @Test fun anIntermediateProductVersionThatWouldCloseACycleDoesNotReturn() {
        publishPainted("1")
        val board = item(Kind.MATERIAL, "Chapa branca", plate)
        publishIntermediateProduct(painted, board)
        catalog.save(group, Kind.MATERIAL, raw.value.copy(isIntermediateProduct = true), raw.id)
        publishIntermediateProduct(raw, painted)
        val refusal =
            "Sem a V2 volta a valer a V1, que hoje não poderia ser publicada. A ficha forma um ciclo com outra ficha publicada. " +
                "Publique outra versão antes de excluir a V2."
        assertEquals(refusal, refusal("intermediate-products/${painted.id}/versions/2"))
        catalog.save(group, Kind.MATERIAL, painted.value.copy(isIntermediateProduct = false), painted.id)
        assertEquals("Cadastro ausente: produto intermediário.", refusal("intermediate-products/${painted.id}/versions/2", 404))
        catalog.save(group, Kind.MATERIAL, painted.value, painted.id)
        publishIntermediateProduct(raw, board)
        remove("intermediate-products/${painted.id}/versions/2")
        assertEquals("[1]", get("intermediate-products/${painted.id}/versions").toString())
    }

    /** O mesmo na ficha antiga de produto, que produz material de estoque: a V1 fecharia um ciclo com a ficha de outro produto. */
    @Test fun aVersionThatWouldCloseACycleDoesNotReturn() {
        val other = item(Kind.PRODUCT, "Outra")
        val (first, second) = item(Kind.MATERIAL, "Verniz", plate) to item(Kind.MATERIAL, "Selador", plate)
        fun publish(product: Item, consumes: Item, produces: Item) {
            val line = PieceLine(support.id, 1, listOf(RouteStep("Corte")))
            val sheet = Sheet(listOf(line), listOf(MaterialLine(consumes.id, plate.id, BigDecimal.ONE)), StockOutput(produces.id, plate.id))
            val draft = sheets.create(group, product.id, sheet)
            sheets.publish(group, product.id, draft.id, draft.revision, author, PlantId("eduk"))
        }
        publish(village, second, first)
        publish(village, raw, first)
        publish(other, first, second)
        assertEquals(
            "Sem a V2 volta a valer a V1, que hoje não poderia ser publicada. A ficha forma um ciclo com outra ficha publicada. " +
                "Publique outra versão antes de excluir a V2.",
            refusal("$versions/2"),
        )
        remove("products/${other.id}/versions/1")
        remove("$versions/2")
        assertEquals("[1]", get(versions).toString())
    }

    @Test fun onlyTheAdministratorRemovesAndTheAuditKeepsTheSheet() {
        publishVillage(1)
        publishVillage(2)
        order(1)
        remove("$versions/1", 403, leader)
        remove("$versions/1")
        remove("$versions/2")
        remove("$versions/2")
        // O tipo do caminho tem de ser o do cadastro.
        remove("parts/${village.id}/versions/1", 404)
        val details = db.queryForList(
            "select reason from access_audit where action='engineering.sheet.remove' order by id",
            String::class.java,
        )
        val name = "${village.value.code} · Vila"
        assertEquals(listOf("$name · V1 (guardada para as OS)", "$name · V2"), details.takeLast(2))
    }

    /** O cadastro publicado que nada usa sai inteiro; o citado em ficha de outro, ou com OS, fica como estava. */
    @Test fun aPublishedItemNobodyUsesIsRemovedWhole() {
        publishPainted("1")
        publishSupport("0.1")
        publishSupport("0.2")
        remove("parts/${support.id}/versions/1")
        assertEquals(
            "${painted.value.code} está em uma ficha técnica ou em uma versão guardada para as OS. Desative o cadastro em vez de excluí-lo.",
            refusal("catalog/material/${painted.id}"),
        )
        assertEquals(1, count("publication", painted))
        remove("catalog/part/${support.id}")
        for (table in listOf("publication", "draft", "removed_publication")) assertEquals(0, count(table, support), table)
        remove("catalog/material/${painted.id}")
    }

    @Test fun thePublishedItemWithOrdersIsRefused() {
        publishVillage(1)
        order(1)
        assertEquals(
            "${village.value.code} já foi usado em outros registros. Desative o cadastro em vez de excluí-lo.",
            refusal("catalog/product/${village.id}"),
        )
    }

    /** A publicação continua imutável no banco: só a versão que a Engenharia excluiu pode ser apagada, e nenhuma muda. */
    @Test fun theDatabaseOnlyErasesARemovedVersion() {
        publishVillage(1)
        publishVillage(2)
        val immutable = "Publicações são imutáveis"
        fun blocked(sql: String) = assertThrows<DataAccessException> { db.update(sql, village.id) }.message.orEmpty()
        assertTrue(immutable in blocked("delete from publication where product_id=? and version=2"))
        db.update("insert into removed_publication(product_id,version,actor_subject,actor_issuer) values(?,2,'a','b')", village.id)
        assertTrue(immutable in blocked("update publication set actor='outro' where product_id=? and version=2"))
        assertTrue("Versão excluída não volta" in blocked("update removed_publication set version=3 where product_id=?"))
        assertEquals(1, db.update("delete from publication where product_id=? and version=2", village.id))
    }
}
