package erp

import erp.access.api.PlantLock
import erp.access.application.DirectoryIdentity
import erp.access.domain.personId
import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.BundleLine
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.harness.Command
import erp.harness.Races
import erp.harness.race
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.stock.api.production.PartDemand
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.sql.SQLException
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Volta ao 10/10, 7.1: cada comando corre contra uma repetição ou um rival e a fábrica fica coerente (ADR 0010). Cada teste
 * abre um grupo e uma fábrica só seus, então as corridas não disputam nada com os outros testes.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CommandRacesTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
    val parts: PartSheetService,
    val demand: PartDemand,
    val plants: PlantLock,
    transactions: PlatformTransactionManager,
) {
    private val transaction = TransactionTemplate(transactions)

    @MockitoBean lateinit var identity: DirectoryIdentity

    private val account = UUID.randomUUID()
    private val group = "race-group-$account"
    private val plant = "race-plant-$account"
    private val unitPath = "/api/units/$plant"
    private val base = "$unitPath/production-orders"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(issuer) }

    @BeforeEach fun factory() {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            account,
            group,
            issuer,
            account.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
    }

    private fun item(kind: Kind, name: String, categoryId: UUID? = null, unitId: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = categoryId, unitId = unitId),
        null,
    ).id
    private val product by lazy { item(Kind.PRODUCT, "Carrinho de madeira") }
    private val wheel by lazy { item(Kind.PART, "Roda") }
    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private fun plate() = item(Kind.MATERIAL, "Placa de MDF", item(Kind.CATEGORY, "Madeira"), unit)
    private fun publish(owner: UUID = product, output: StockOutput? = null): Int {
        val sheet = Sheet(listOf(PieceLine(wheel, 4, listOf(RouteStep("Corte"), RouteStep("Montagem")))), emptyList(), output)
        val draft = sheets.create(GroupId(group), owner, sheet)
        return sheets.publishIn(db, plant, GroupId(group), owner, draft, draft.revision, Actor("teste", "Direção"))
    }
    private fun put(path: String, body: Any? = null, status: Int = 200): JsonNode {
        val response = mvc.put(path) {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }
    private fun get(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }
    private fun count(sql: String, vararg args: Any): Int = db.one(sql, Int::class.java, *args)
    private fun audits(action: String) = count("select count(*) from access_audit where plant_id=? and action=?", plant, action)

    private fun command(method: HttpMethod, path: String, body: Any? = null) = Command(method, path, body?.let(json::writeValueAsString))
    private fun putting(path: String, body: Any? = null) = command(HttpMethod.PUT, path, body)
    private fun posting(path: String, body: Any) = command(HttpMethod.POST, path, body)
    private fun patching(path: String, body: Any) = command(HttpMethod.PATCH, path, body)
    private fun deleting(path: String) = command(HttpMethod.DELETE, path)
    private fun race(vararg commands: Command) = mvc.race(admin, *commands)
    private fun twice(command: Command) = race(command, command)

    /** OS de [kits] kits do produto, liberada e com todas as etapas apontadas. */
    private fun finishedOrder(kits: Int): String {
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to kits))
        put("$order/release")
        for (step in 0..1) {
            put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to kits * 4, TOOK))
        }
        return order
    }

    /** Toda venda sai de um canal cadastrado e habilitado (C8). */
    private val channel by lazy {
        command(HttpMethod.PATCH, "$unitPath/costs/channels/whatsapp", mapOf("active" to true)).let { assertEquals(listOf(200), race(it)) }
        "whatsapp"
    }
    private fun sale(quantity: Int) = mapOf(
        "date" to "2026-11-23",
        "productId" to product,
        "quantity" to quantity,
        "channel" to "Loja",
        "channelId" to channel,
        "unitPrice" to "40",
    )

    @Test
    @Tag("concurrency")
    @Races("POST /api/units/{plant}/catalog/{kind}")
    fun twoCreationsOfOneCodeHaveOneWinner() {
        val code = "CORRIDA-${account.toString().take(8)}"
        val created = listOf("Roda A", "Roda B").map { posting("$unitPath/catalog/part", mapOf("code" to code, "name" to it)) }
        assertEquals(listOf(200, 409), race(*created.toTypedArray()))
        assertEquals(1, count("select count(*) from item where group_id=? and code=?", group, code))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/catalog/{kind}/{id}", "DELETE /api/units/{plant}/catalog/{kind}/{id}")
    fun anItemEditedTwiceKeepsOneWholeEditAndIsRemovedOnce() {
        val code = "CORRIDA-${account.toString().take(8)}"
        val id = catalog.save(GroupId(group), Kind.PART, ItemInput(code, "Roda"), null).id
        val path = "$unitPath/catalog/part/$id"
        val names = listOf("Roda pintada", "Roda lixada")
        val edits = names.map { putting(path, mapOf("code" to code, "name" to it, "revision" to 1)) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertTrue(db.one("select name from item where id=?", String::class.java, id) in names)
        assertEquals(listOf(204, 404), twice(deleting(path)))
        assertEquals(0, count("select count(*) from item where id=?", id))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/products/{product}/drafts",
        "PUT /api/units/{plant}/products/{product}/drafts/{id}",
        "POST /api/units/{plant}/products/{product}/drafts/{id}/publication",
        "DELETE /api/units/{plant}/products/{product}/drafts/{id}",
    )
    fun draftsRaceWithoutLosingAnEditOrPublishingTwice() {
        db.update("insert into sector(plant_id,id,name) values(?,'corte','Corte')", plant)
        val drafts = "$unitPath/products/$product/drafts"
        fun sheet(perKit: Int) = Sheet(listOf(PieceLine(wheel, perKit, listOf(RouteStep("Corte")))), emptyList())
        assertEquals(listOf(200, 200), twice(posting(drafts, sheet(1))))
        val ids = db.queryForList("select id from draft where product_id=?", UUID::class.java, product).filterNotNull()
        assertEquals(2, ids.size)
        val (kept, dropped) = ids
        val edits = listOf(2, 3).map { putting("$drafts/$kept", mapOf("revision" to 1, "sheet" to sheet(it))) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(200, 200), twice(posting("$drafts/$kept/publication", mapOf("revision" to 2))))
        assertEquals(1, count("select count(*) from publication where draft_id=?", kept))
        assertEquals(listOf(204, 404), twice(deleting("$drafts/$dropped?revision=1")))
    }

    /**
     * O rascunho do produto, novo ou editado, contra excluir o material que ele cita: a trava do catálogo põe um antes do outro. Ou
     * os rascunhos ficam com o material e a exclusão recusa (409), ou ele sai antes e nenhum rascunho o encontra (404).
     */
    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/products/{product}/drafts",
        "PUT /api/units/{plant}/products/{product}/drafts/{id}",
        "DELETE /api/units/{plant}/catalog/{kind}/{id}",
    )
    fun aProductDraftRacesWithARemovedMaterialWithoutCitingIt() {
        val drafts = "$unitPath/products/$product/drafts"
        val family = item(Kind.CATEGORY, "Madeira")
        val pieces = listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte"))))
        repeat(ROUNDS) { round ->
            val board = item(Kind.MATERIAL, "Placa de MDF", family, unit)
            val open = sheets.create(GroupId(group), product, Sheet(pieces, emptyList()))
            val citing = Sheet(pieces, listOf(MaterialLine(board, unit, BigDecimal.ONE)))
            val outcome = race(
                posting(drafts, citing),
                putting("$drafts/${open.id}", mapOf("revision" to open.revision, "sheet" to citing)),
                deleting("$unitPath/catalog/material/$board"),
            )
            val kept = count("select count(*) from item where id=?", board)
            assertEquals(if (kept == 1) listOf(200, 200, 409) else listOf(204, 404, 404), outcome, "rodada $round")
            assertEquals(2 * kept, count("select count(*) from draft where product_id=? and body like ?", product, "%$board%"))
        }
    }

    /** Composição, 2.2: a ficha do produto intermediário corre como a do produto, e a trava do catálogo barra excluir o insumo citado. */
    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/intermediate-products/{intermediateProduct}/drafts",
        "PUT /api/units/{plant}/intermediate-products/{intermediateProduct}/drafts/{id}",
        "POST /api/units/{plant}/intermediate-products/{intermediateProduct}/drafts/{id}/publication",
        "DELETE /api/units/{plant}/intermediate-products/{intermediateProduct}/drafts/{id}",
    )
    fun intermediateProductDraftsRaceWithoutLosingAnEditOrARawMaterial() {
        db.update("insert into sector(plant_id,id,name) values(?,'pintura','Pintura')", plant)
        val family = item(Kind.CATEGORY, "Madeira")
        val (raw, paint) = listOf("Placa crua", "Tinta").map { item(Kind.MATERIAL, it, family, unit) }
        val input =
            ItemInput(UUID.randomUUID().toString(), "Placa pintada", categoryId = family, unitId = unit, isIntermediateProduct = true)
        val intermediateProduct = "$unitPath/intermediate-products/${catalog.save(GroupId(group), Kind.MATERIAL, input, null).id}"
        val drafts = "$intermediateProduct/drafts"
        fun sheet(minutes: Int, vararg inputs: UUID) = IntermediateProductSheet(
            inputs.map { IntermediateProductMaterial(it, unit, BigDecimal.ONE) },
            listOf(RouteStep("Pintura")),
            mapOf("Pintura" to minutes.toBigDecimal()),
        )
        assertEquals(listOf(200, 200), twice(posting(drafts, sheet(1, raw))))
        val kept = get("$intermediateProduct/draft")["draft"]["id"].stringValue()
        val edits = listOf(2, 3).map { putting("$drafts/$kept", mapOf("revision" to 1, "sheet" to sheet(it, raw))) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(200, 200), twice(posting("$drafts/$kept/publication", mapOf("revision" to 2))))
        assertEquals(1, count("select count(*) from publication where draft_id=?", UUID.fromString(kept)))
        val dropped = get("$intermediateProduct/draft")["draft"]["id"].stringValue()
        assertEquals(listOf(204, 404), twice(deleting("$drafts/$dropped?revision=1")))
        // Sem a trava, o rascunho leria a tinta antes de a exclusão gravar, e os dois passariam (200 e 204).
        val outcome = race(posting(drafts, sheet(1, raw, paint)), deleting("$unitPath/catalog/material/$paint"))
        assertTrue(outcome in listOf(listOf(200, 409), listOf(204, 404)), outcome.toString())
    }

    /**
     * ADR 0027: duas telas publicam ao mesmo tempo, uma a placa verde feita da branca e a outra a branca feita da verde. A trava do
     * catálogo deixa uma passar; a outra já vê a ficha da primeira e recebe 409. Sem a trava, as duas passariam e o ciclo nasceria.
     */
    @Test
    @Tag("concurrency")
    @Races("POST /api/units/{plant}/intermediate-products/{intermediateProduct}/drafts/{id}/publication")
    fun twoPublicationsNeverCloseACycle() {
        db.update("insert into sector(plant_id,id,name) values(?,'pintura','Pintura')", plant)
        val family = item(Kind.CATEGORY, "Madeira")
        val (white, green) = listOf("Placa branca", "Placa verde").map {
            val input = ItemInput(UUID.randomUUID().toString(), it, categoryId = family, unitId = unit, isIntermediateProduct = true)
            catalog.save(GroupId(group), Kind.MATERIAL, input, null).id
        }
        val publications = listOf(white to green, green to white).map { (intermediateProduct, input) ->
            val drafts = "$unitPath/intermediate-products/$intermediateProduct"
            val sheet =
                IntermediateProductSheet(listOf(IntermediateProductMaterial(input, unit, BigDecimal.ONE)), listOf(RouteStep("Pintura")))
            assertEquals(200, race(posting("$drafts/drafts", sheet)).single())
            val draft = get("$drafts/draft")["draft"]["id"].stringValue()
            posting("$drafts/drafts/$draft/publication", mapOf("revision" to 1))
        }
        assertEquals(listOf(200, 409), race(*publications.toTypedArray()))
        assertEquals(1, count("select count(*) from publication where product_id in (?,?)", white, green))
    }

    /** Composição, 3.2: a ficha da peça corre como a do produto intermediário, e a trava do catálogo barra excluir o insumo citado. */
    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/parts/{part}/drafts",
        "PUT /api/units/{plant}/parts/{part}/drafts/{id}",
        "POST /api/units/{plant}/parts/{part}/drafts/{id}/publication",
        "DELETE /api/units/{plant}/parts/{part}/drafts/{id}",
    )
    fun partDraftsRaceWithoutLosingAnEditOrAnInput() {
        db.update("insert into sector(plant_id,id,name) values(?,'montagem','Montagem')", plant)
        val family = item(Kind.CATEGORY, "Madeira")
        val (board, glue) = listOf("Placa pintada", "Cola").map { item(Kind.MATERIAL, it, family, unit) }
        val part = "$unitPath/parts/$wheel"
        val drafts = "$part/drafts"
        fun sheet(minutes: Int, vararg inputs: UUID) = PartSheet(
            inputs.map { PartInput(it, unit, BigDecimal.ONE) },
            listOf(RouteStep("Montagem")),
            mapOf("Montagem" to minutes.toBigDecimal()),
        )
        assertEquals(listOf(200, 200), twice(posting(drafts, sheet(1, board))))
        val kept = get("$part/draft")["draft"]["id"].stringValue()
        val edits = listOf(2, 3).map { putting("$drafts/$kept", mapOf("revision" to 1, "sheet" to sheet(it, board))) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(200, 200), twice(posting("$drafts/$kept/publication", mapOf("revision" to 2))))
        assertEquals(1, count("select count(*) from publication where draft_id=?", UUID.fromString(kept)))
        val dropped = get("$part/draft")["draft"]["id"].stringValue()
        assertEquals(listOf(204, 404), twice(deleting("$drafts/$dropped?revision=1")))
        // Sem a trava, o rascunho leria a cola antes de a exclusão gravar, e os dois passariam (200 e 204).
        val outcome = race(posting(drafts, sheet(1, board, glue)), deleting("$unitPath/catalog/material/$glue"))
        assertTrue(outcome in listOf(listOf(200, 409), listOf(204, 404)), outcome.toString())
    }

    /**
     * Composição, 4.5: duas telas pedem a nova versão do mesmo produto desatualizado. A trava do catálogo deixa uma publicar
     * com a ficha de hoje da peça; a outra vê que a versão já não é a última e recebe 409, sem uma terceira versão.
     */
    @Test
    @Tag("concurrency")
    @Races("POST /api/units/{plant}/products/{product}/versions/{version}/republication")
    fun twoRepublicationsOfTheSameVersionPublishOnce() {
        val board = item(Kind.MATERIAL, "Placa pintada", item(Kind.CATEGORY, "Madeira"), unit)
        val author = Actor("teste", "Direção")
        fun publishPart(perPiece: String) {
            val sheet = PartSheet(listOf(PartInput(board, unit, perPiece.toBigDecimal())), listOf(RouteStep("Corte")))
            val draft = parts.create(GroupId(group), wheel, sheet)
            parts.publish(GroupId(group), wheel, draft.id, draft.revision, author, PlantId("eduk"))
        }
        publishPart("0.1")
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 4)), emptyList()))
        sheets.publish(GroupId(group), product, draft.id, draft.revision, author, PlantId("eduk"))
        publishPart("0.2")
        val republication = command(HttpMethod.POST, "$unitPath/products/$product/versions/1/republication")
        assertEquals(listOf(200, 409), twice(republication))
        assertEquals(listOf(1, 2), sheets.versions(GroupId(group), product))
    }

    /**
     * ADR 0020: duas exclusões da mesma versão deixam uma só, sem erro. A exclusão contra a OS nova: ou a OS nasce antes e a
     * versão fica guardada para ela, ou a versão sai antes e a OS é recusada. Nunca uma OS sem a ficha dela.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "DELETE /api/units/{plant}/products/{product}/versions/{version}",
        "DELETE /api/units/{plant}/intermediate-products/{intermediateProduct}/versions/{version}",
        "DELETE /api/units/{plant}/parts/{part}/versions/{version}",
    )
    fun aVersionLeavesOnceAndNeverFromUnderANewOrder() {
        val family = item(Kind.CATEGORY, "Madeira")
        val painted = catalog.save(
            GroupId(group),
            Kind.MATERIAL,
            ItemInput(UUID.randomUUID().toString(), "Placa pintada", categoryId = family, unitId = unit, isIntermediateProduct = true),
            null,
        ).id
        val own = listOf("products" to product, "intermediate-products" to painted, "parts" to wheel)
        for ((path, owner) in own) {
            val draft = UUID.randomUUID()
            db.update("insert into draft(id,product_id,revision,body) values(?,?,1,'{}')", draft, owner)
            db.update(
                "insert into publication(product_id,version,draft_id,actor,body) values(?,90,?,'teste','{}')",
                owner,
                draft,
            )
            assertEquals(listOf(204, 204), twice(deleting("$unitPath/$path/$owner/versions/90")), path)
            assertEquals(1, count("select count(*) from removed_publication where product_id=?", owner), path)
        }
        repeat(4) {
            val version = publish()
            val order = "$base/${UUID.randomUUID()}"
            val creation = putting(order, mapOf("productId" to product, "version" to version, "quantity" to 1))
            val outcome = race(creation, deleting("$unitPath/products/$product/versions/$version"))
            assertTrue(outcome in listOf(listOf(200, 204), listOf(204, 409)), outcome.toString())
            val kept = count("select count(*) from publication where product_id=? and version=?", product, version)
            assertEquals(if (200 in outcome) 1 else 0, kept)
            assertEquals(emptyList<Int>(), sheets.versions(GroupId(group), product))
        }
    }

    /** ADR 0020: a OS nova contra excluir o produto publicado: ou a OS o mantém (409), ou ela não o encontra (404). */
    @Test
    @Tag("concurrency")
    @Races("DELETE /api/units/{plant}/catalog/{kind}/{id}", "PUT /api/units/{plant}/production-orders/{id}")
    fun aPublishedProductLeavesWholeOrStaysForTheNewOrder() {
        repeat(4) {
            val toy = item(Kind.PRODUCT, "Brinquedo")
            assertEquals(1, publish(toy))
            val creation = putting("$base/${UUID.randomUUID()}", mapOf("productId" to toy, "version" to 1, "quantity" to 1))
            val outcome = race(creation, deleting("$unitPath/catalog/product/$toy"))
            assertTrue(outcome in listOf(listOf(200, 409), listOf(204, 404)), outcome.toString())
            assertEquals(if (200 in outcome) 1 else 0, count("select count(*) from publication where product_id=?", toy))
        }
    }

    /**
     * Composição, 4.7: a conversão cria o rascunho da ficha da peça com a cola enquanto outra tela exclui a cola. A trava do
     * catálogo põe uma antes da outra: ou o rascunho nasce e a exclusão recusa (409), ou a cola some antes e a conversão não a
     * encontra (404). Nunca um rascunho com um cadastro excluído.
     */
    @Test
    @Tag("concurrency")
    @Races("POST /api/units/{plant}/products/{product}/conversion")
    fun aConversionRacingTheRemovalOfAnInputKeepsTheInputOrRefuses() {
        val glue = item(Kind.MATERIAL, "Cola", item(Kind.CATEGORY, "Química"), unit)
        assertEquals(1, publish())
        val sheet = PartSheet(listOf(PartInput(glue, unit, BigDecimal.ONE)), listOf(RouteStep("Corte"), RouteStep("Montagem")))
        val body = mapOf("version" to 1, "parts" to mapOf(wheel to sheet), "direct" to emptyList<UUID>())
        val outcome = race(posting("$unitPath/products/$product/conversion", body), deleting("$unitPath/catalog/material/$glue"))
        assertTrue(outcome in listOf(listOf(200, 409), listOf(204, 404)), outcome.toString())
    }

    /**
     * O preço digitado vale por unidade do material: contra a troca da unidade, só um dos dois grava. Ou o preço entra e o cadastro
     * recusa a troca, ou a unidade troca e o preço na anterior é recusado; nunca um preço numa unidade que o material não tem.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/purchases/prices/{materialId}", "PUT /api/units/{plant}/catalog/{kind}/{id}")
    fun aTypedPriceAndAUnitChangeHaveOneWinner() {
        val kilo = item(Kind.UNIT, "Quilo")
        val category = item(Kind.CATEGORY, "Madeira")
        repeat(5) {
            val board = item(Kind.MATERIAL, "Placa de MDF", category, unit)
            val swapped = mapOf(
                "code" to board.toString(),
                "name" to "Placa de MDF",
                "categoryId" to category,
                "unitId" to kilo,
                "revision" to 1,
            )
            val outcome = race(
                putting("$unitPath/purchases/prices/$board", mapOf("unitId" to unit, "unitPrice" to "7.90")),
                putting("$unitPath/catalog/material/$board", swapped),
            )
            assertEquals(listOf(200, 409), outcome)
            val priced = count("select count(*) from material_price where material_id=?", board)
            assertEquals(priced, count("select count(*) from item where id=? and unit_id=?", board, unit))
        }
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PATCH /api/units/{plant}/costs/channels/{channelId}",
        "PATCH /api/units/{plant}/costs/products/{productId}/channels/{channelId}",
    )
    fun partialChannelChangesThatRaceKeepBothValues() {
        val costs = "$unitPath/costs"
        val changes = listOf(mapOf("rates" to mapOf("commission" to 1234)), mapOf("active" to true))
        assertEquals(listOf(200, 200), race(*changes.map { patching("$costs/channels/ml", it) }.toTypedArray()))
        val listings = listOf(mapOf("ref" to 5300), mapOf("fixedOverride" to 250))
        assertEquals(listOf(200, 200), race(*listings.map { patching("$costs/products/$product/channels/ml", it) }.toTypedArray()))
        val ml = get("$costs/channels?productId=$product").single { it["id"].stringValue() == "ml" }
        assertEquals(
            listOf(true, 1234L, 5300L, 250L),
            listOf(
                ml["active"].booleanValue(),
                ml["rates"]["commission"].longValue(),
                ml["ref"].longValue(),
                ml["fixedOverride"].longValue(),
            ),
        )
        assertEquals(listOf(2, 2), listOf(audits("costs.channel.change"), audits("costs.listing.change")))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/costs/products/{productId}/base-price",
        "PUT /api/units/{plant}/costs/stage-rates",
        "POST /api/units/{plant}/costs/products/{product}/versions/{version}/simulation",
    )
    fun equalPricesAndRatesSavedTogetherAuditOnceAndSimulationsAgree() {
        val costs = "$unitPath/costs"
        assertEquals(listOf(200, 200), twice(putting("$costs/products/$product/base-price", mapOf("price" to 3590))))
        assertEquals(listOf(200, 200), twice(putting("$costs/stage-rates", mapOf("Corte" to "10"))))
        assertEquals(listOf(1, 1), listOf(audits("costs.base-price.change"), audits("costs.stage-rate.change")))
        publish()
        val simulation = mapOf(
            "method" to "average",
            "stages" to listOf("Corte", "Montagem").map { mapOf("name" to it, "minutes" to "6", "rate" to "60") },
            "external" to "0",
            "channel" to "Loja",
            "commission" to "10",
            "tax" to "5",
            "margin" to "25",
        )
        assertEquals(listOf(200, 200), twice(posting("$costs/products/$product/versions/1/simulation", simulation)))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/costs/internal-orders/{id}/estimate",
        "PUT /api/units/{plant}/costs/internal-orders/{id}/estimate/correction",
    )
    fun anInternalOrderTakesOneEstimateAndOneEqualCorrection() {
        val producer = item(Kind.PRODUCT, "Placas intermediárias")
        val version = publish(producer, StockOutput(plate(), unit))
        val id = UUID.randomUUID()
        put("$base/$id", mapOf("productId" to producer, "quantity" to 10, "version" to version))
        val estimate = "$unitPath/costs/internal-orders/$id/estimate"
        val estimates = listOf("0.03", "0.04").map { putting(estimate, mapOf("unitCost" to it, "source" to "Ensaio")) }
        assertEquals(listOf(200, 409), race(*estimates.toTypedArray()))
        val fixed = mapOf("unitCost" to "0.05", "source" to "Ensaio refeito", "reason" to "Digitei errado")
        assertEquals(listOf(200, 200), twice(putting("$estimate/correction", fixed)))
        assertEquals(1, audits("costs.estimate.correct"))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}",
        "PUT /api/units/{plant}/production-orders/{id}/finished-receipts/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/corrections/{key}",
    )
    fun anOrderIsCreatedOnceAndItsKitsAreReceivedAndRecountedOnce() {
        publish()
        val id = UUID.randomUUID()
        assertEquals(listOf(200, 200), twice(putting("$base/$id", mapOf("productId" to product, "version" to 1, "quantity" to 2))))
        assertEquals(1, count("select count(*) from production_order where id=?", id))
        val order = finishedOrder(2)
        val receipts = List(2) { putting("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 2)) }
        assertEquals(listOf(200, 409), race(*receipts.toTypedArray()))
        val receipt = db.one(
            "select request_id from finished_kit_receipt where order_id=?",
            UUID::class.java,
            UUID.fromString(order.substringAfterLast('/')),
        )
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 1, "reason" to "Recontagem física")
        assertEquals(listOf(200, 409), race(*List(2) { putting("$order/corrections/${UUID.randomUUID()}", recount) }.toTypedArray()))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/corrections/{key}/resolution")
    fun aPendingRecountIsResolvedOnce() {
        publish()
        val order = finishedOrder(30)
        val receipt = UUID.randomUUID()
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 29))
        put("$unitPath/sales/${UUID.randomUUID()}", sale(29))
        val correction = "$order/corrections/${UUID.randomUUID()}"
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 28, "reason" to "Recontagem física")
        assertEquals("pending", put(correction, recount)["state"].stringValue())
        put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))
        assertEquals(listOf(200, 200), twice(putting("$correction/resolution", mapOf("reason" to "Conferência complementar"))))
        assertEquals(29, get("$order/finished-receipts")["received"].intValue())
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/outsourcing/{key}",
        "PUT /api/units/{plant}/outsourcing/{key}/supplements/{event}",
    )
    fun rivalShipmentsAndSupplementsOfOneLotHaveOneWinner() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to 5))
        put("$order/release")
        val lot = mapOf(
            "orderId" to UUID.fromString(order.substringAfterLast('/')),
            "contractUnit" to "kit",
            "quantity" to 5,
            "date" to "2026-11-26",
            "partner" to "Montagem",
            "unitPrice" to "2",
        )
        val shipments = List(2) { putting("$unitPath/outsourcing/${UUID.randomUUID()}", lot) }
        assertEquals(listOf(200, 409), race(*shipments.toTypedArray()))
        val shipment = shipments.single {
            count("select count(*) from external_shipment where id=?", UUID.fromString(it.path.substringAfterLast('/'))) ==
                1
        }
        put(
            "${shipment.path}/returns/${UUID.randomUUID()}",
            mapOf("date" to "2026-11-27", "returned" to 3, "lost" to 2, "note" to "Parcial"),
        )
        val supply = mapOf("date" to "2026-11-28", "quantity" to 2, "note" to "Complemento")
        assertEquals(
            listOf(200, 409),
            race(
                *List(2) {
                    putting("${shipment.path}/supplements/${UUID.randomUUID()}", supply)
                }.toTypedArray(),
            ),
        )
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/outsourcing/{key}/closure/{event}")
    fun rivalClosuresOfOneLotWithLossHaveOneWinner() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to 5))
        put("$order/release")
        val lot = "$unitPath/outsourcing/${UUID.randomUUID()}"
        put(
            lot,
            mapOf(
                "orderId" to UUID.fromString(order.substringAfterLast('/')),
                "contractUnit" to "kit",
                "quantity" to 5,
                "date" to "2026-11-26",
                "partner" to "Montagem",
                "unitPrice" to "2",
            ),
        )
        put("$lot/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 4, "lost" to 1, "note" to "Parcial"))
        assertEquals(listOf(200, 409), race(*List(2) { putting("$lot/closure/${UUID.randomUUID()}") }.toTypedArray()))
        val shipment = UUID.fromString(lot.substringAfterLast('/'))
        assertEquals(1, count("select count(*) from external_shipment where id=? and release_event is not null", shipment))
        assertEquals(1, count("select count(*) from external_closure where shipment_id=?", shipment))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
        "PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation",
    )
    fun rivalPartMovementsHaveOneWinnerAndASeparationIsCancelledOnce() {
        publish()
        val planning = "$unitPath/planning"
        val moves = "$unitPath/stock/parts/$wheel/movements"
        put("${finishedOrder(10)}/closure", mapOf("reason" to "Lote encerrado"))
        val assembly = mapOf("kind" to "assembly", "quantity" to 40, "reason" to "Dez kits montados")
        assertEquals(listOf(200, 409), race(*List(2) { putting("$moves/${UUID.randomUUID()}", assembly) }.toTypedArray()))
        put("$moves/${UUID.randomUUID()}", mapOf("kind" to "opening", "quantity" to 4, "reason" to "Inventário"))
        val id = UUID.randomUUID()
        put("$base/$id", mapOf("productId" to product, "version" to 1, "quantity" to 1))
        put("$base/$id/release")
        val separation = "$planning/orders/$id/separations/${UUID.randomUUID()}"
        put(separation, mapOf("quantity" to 1))
        assertEquals(listOf(200, 200), twice(putting("$separation/cancellation")))
    }

    /** A OS de 10 kits liberada, com o corte das 40 Rodas e mais 5 de excedente ao estoque na chave [key]. */
    private fun excessCut(key: UUID = UUID.randomUUID()): Pair<String, Command> {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to 10))
        put("$order/release")
        val body = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 40, "excess" to 5, "excessTo" to "stock", TOOK)
        return order to putting("$order/reports/$key", body)
    }

    private fun excessMoves() = count("select count(*) from piece_movement where plant_id=? and kind='excess'", plant)

    /** O mesmo apontamento com excedente, em duas threads: a trava da OS deixa a segunda ver a repetição, e entra uma vez. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun rivalExcessReportsEnterTheStockOnce() {
        val (_, report) = excessCut()
        assertEquals(listOf(200, 200), twice(report))
        assertEquals(1, excessMoves())
    }

    /**
     * Dois excedentes da mesma OS, 30 e 20 Rodas, com chaves diferentes: cada um cabe no lote de 40, os dois não. A trava da OS
     * põe um antes do outro, e o segundo já conta o primeiro.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun rivalExcessReportsStayWithinOneLot() {
        publish()
        val order = releasedOrder()
        put("$order/reports/${UUID.randomUUID()}", cutStep + mapOf("quantity" to 40, TOOK))
        val rivals = listOf(30, 20).map {
            putting("$order/reports/${UUID.randomUUID()}", cutStep + mapOf("quantity" to 0, "excess" to it, "excessTo" to "stock", TOOK))
        }
        assertEquals(listOf(200, 409), race(*rivals.toTypedArray()))
        assertEquals(1, excessMoves())
    }

    /** OS de 10 kits do produto publicado, liberada, com o Corte das 40 Rodas à espera. */
    private fun releasedOrder(): String {
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to 10))
        put("$order/release")
        return order
    }

    private val cutStep = mapOf("pieceIndex" to 0, "stepIndex" to 0)
    private fun starts() = count("select count(*) from production_stage_start where plant_id=?", plant)

    /**
     * Início e fim da tarefa: a mesma chave em duas threads, e a mesma pessoa iniciando o Corte em duas telas, com chaves
     * diferentes; a trava da OS deixa um início em cada OS.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/stage-starts/{requestId}")
    fun twoStartsOfTheSamePersonKeepOne() {
        publish()
        assertEquals(listOf(200, 200), twice(putting("${releasedOrder()}/stage-starts/${UUID.randomUUID()}", cutStep)))
        assertEquals(1, starts())
        val order = releasedOrder()
        val screens = List(2) { putting("$order/stage-starts/${UUID.randomUUID()}", cutStep) }
        assertEquals(listOf(200, 200), race(*screens.toTypedArray()))
        assertEquals(2, starts())
    }

    /**
     * Duas correções do mesmo apontamento, com chaves diferentes: a trava da OS põe uma antes da outra, as duas valem e o histórico
     * fica com a última; a mesma chave em duas threads grava uma só.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/worked-corrections/{requestId}")
    fun twoCorrectionsOfTheSameReportKeepTheLast() {
        publish()
        val order = releasedOrder()
        val report = put(
            "$order/reports/${UUID.randomUUID()}",
            cutStep + mapOf("quantity" to 1, TOOK),
        )["reports"].single()["requestId"].stringValue()
        val fix = { minutes: Int, key: UUID ->
            putting("$order/worked-corrections/$key", mapOf("reportId" to report, "minutes" to minutes))
        }
        val same = UUID.randomUUID()
        assertEquals(listOf(204, 204), twice(fix(40, same)))
        assertEquals(1, count("select count(*) from production_report_worked_fix where plant_id=?", plant))
        assertEquals(listOf(204, 204), race(fix(50, UUID.randomUUID()), fix(60, UUID.randomUUID())))
        assertEquals(3, count("select count(*) from production_report_worked_fix where plant_id=?", plant))
        val last = count("select fixed_minutes from stage_report_author where plant_id=? and request_id=?", plant, report)
        assertTrue(last == 50 || last == 60, "$last")
    }

    /**
     * Cancelar o início enquanto a mesma pessoa aponta a etapa: a trava da OS põe um antes do outro, e no fim o início sumiu e o
     * apontamento ficou gravado com tempo. Se o apontamento vem antes, ele consome o início e o tempo é medido; se o cancelamento
     * vem antes, o apontamento fica sem início e vale o tempo informado, que o corpo leva por isso.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "DELETE /api/units/{plant}/production-orders/{id}/stage-starts/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}",
    )
    fun aCancelRacingTheReportNeverLosesTheTime() {
        publish()
        val order = releasedOrder()
        val key = UUID.randomUUID()
        put("$order/stage-starts/$key", cutStep)
        val report = putting("$order/reports/${UUID.randomUUID()}", cutStep + mapOf("quantity" to 1, TOOK))
        assertEquals(listOf(200, 200), race(deleting("$order/stage-starts/$key"), report))
        assertEquals(0, starts())
        assertEquals(1, count("select count(*) from production_stage_report where plant_id=? and worked_minutes is not null", plant))
        assertEquals(listOf(200, 200), twice(deleting("$order/stage-starts/$key")))
    }

    /**
     * O estorno do apontamento e a perda manual das 5 Rodas do excedente travam a mesma conta da peça: um leva, o outro é
     * recusado, e o livre de Roda·Corte nunca fica negativo.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/report-reversals/{requestId}",
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
    )
    fun aReversalAndAStockLossNeverTakeTheSameExcess() {
        val key = UUID.randomUUID()
        val (order, report) = excessCut(key)
        assertEquals(listOf(200), race(report))
        val loss = mapOf("kind" to "loss", "quantity" to 5, "reason" to "Quebra", "stage" to "Corte")
        val statuses = race(
            putting("$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to key)),
            putting("$unitPath/stock/parts/$wheel/movements/${UUID.randomUUID()}", loss),
        )
        assertEquals(listOf(200, 409), statuses)
        val cut = get("$unitPath/stock/parts/$wheel")["stages"].single { it["stage"].stringValue() == "Corte" }
        assertEquals(0L, cut["free"].longValue())
    }

    /**
     * A OS de 10 kits recebeu 5 Rodas do estoque na Montagem e já montou 38 das 40: o encerramento (duas vezes) e um apontamento
     * de 1 na Montagem travam a OS. Sai uma devolução só, com o que esperava na Montagem no estado final: 1 ou 2.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/closure",
        "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}",
    )
    fun closingAndAReportOnTheSameOrderGiveBackOnce() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, mapOf("productId" to product, "version" to 1, "quantity" to 10))
        put("$order/release")
        val parts = listOf(StockPart(UUID.randomUUID(), 0, 1, 5, null))
        transaction.executeWithoutResult { demand.receive(GroupId(group), PlantId(plant), mapOf(id to parts), Actor("teste", "Estoque")) }
        put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 35, TOOK))
        put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 38, TOOK))
        val closure = putting("$order/closure", mapOf("reason" to "Lote encerrado"))
        val report = putting("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 1, "quantity" to 1, TOOK))
        val statuses = race(closure, closure, report)
        assertTrue(statuses == listOf(200, 200, 200) || statuses == listOf(200, 200, 409), statuses.toString())
        val waiting = get("$order/execution")["pieces"].single()["steps"][1]["available"].stringValue().toInt()
        val given = db.queryForList("select quantity from piece_movement where plant_id=? and kind='giveBack'", Int::class.java, plant)
        assertEquals(listOf(waiting), given)
    }

    /**
     * ADR 0045: a OS de 10 kits terminou as 40 Rodas, separou 2 kits e conferiu 8, dois deles os separados: guarda 8 Rodas. No
     * encerramento, que as solta e soma a OS no total, duas montagens avulsas de 8 e uma de 9 correm atrás delas: no máximo uma
     * de 8 passa, e só depois do encerramento. A de 9 nunca passa: em momento nenhum há Roda livre a mais.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/closure",
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
    )
    fun aClosureNeverShowsAPartFreeTwice() {
        publish()
        val order = finishedOrder(10)
        val separations = "$unitPath/planning/orders/${order.substringAfterLast('/')}/separations"
        put("$separations/${UUID.randomUUID()}", mapOf("quantity" to 2))
        put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 8))
        val part = "$unitPath/stock/parts/$wheel"
        val taking = listOf(8, 8, 9).map {
            putting("$part/movements/${UUID.randomUUID()}", mapOf("kind" to "assembly", "quantity" to it, "reason" to "Avulsa"))
        }
        val statuses = race(putting("$order/closure", mapOf("reason" to "Lote encerrado")), *taking.toTypedArray())
        assertTrue(statuses == listOf(200, 200, 409, 409) || statuses == listOf(200, 409, 409, 409), statuses.toString())
        val left = if (statuses[1] == 200) 0 else 8
        val detail = get(part)
        assertEquals(listOf(left, 0, left), listOf("physical", "reserved", "free").map { detail[it].intValue() })
    }

    /**
     * Duas recontagens da mesma OS encerrada, de 10 para 8 e para 7 kits: só uma vale, e o total das peças usadas anda só por ela.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/corrections/{key}")
    fun rivalRecountsOfAClosedOrderMoveTheTotalOnce() {
        publish()
        val order = finishedOrder(10)
        val receipt = UUID.randomUUID()
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 10))
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        val recounts = listOf(8, 7).map {
            val body = mapOf("receiptId" to receipt, "revision" to 0, "counted" to it, "reason" to "Recontagem física")
            putting("$order/corrections/${UUID.randomUUID()}", body)
        }
        assertEquals(listOf(200, 409), race(*recounts.toTypedArray()))
        val used = get("$order/finished-receipts")["received"].intValue() * 4
        assertEquals(used, count("select assembled from production_settled_part where plant_id=? and part_id=?", plant, wheel))
        val detail = get("$unitPath/stock/parts/$wheel")
        assertEquals(listOf(40 - used, 40 - used), listOf("physical", "free").map { detail[it].intValue() })
    }

    /**
     * Duas OS de 10 kits já cortaram o lote e mandam 5 Rodas de excedente cada a Roda·Corte (com a placa que gastaram), um
     * inventário inicial põe 3 e a OS de 2 kits, que precisa de 8, é liberada, tudo ao mesmo tempo: a liberação e a reserva
     * depois de cada entrada travam OS, peças e materiais nessa ordem. Cada Roda é reservada uma vez: 8 para a OS nova, 5
     * livres, nenhum saldo negativo e nenhum deadlock.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/release",
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
    )
    fun stockEntriesAndAReleaseAllocateEachPartOnce() {
        val material = plate()
        val cutting = StepParameter(ParameterKind.MATERIAL, "Placa", materialId = material, unitId = unit, quantity = BigDecimal.ONE)
        val route = listOf(RouteStep("Corte", parameters = listOf(cutting)), RouteStep("Montagem"))
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 4, route)), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        put("$unitPath/stock/materials/$material/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "100"))
        val used = listOf(mapOf("materialId" to material, "quantity" to "1"))
        val excess = List(2) {
            val order = "$base/${UUID.randomUUID()}"
            put(order, mapOf("productId" to product, "version" to 1, "quantity" to 10))
            put("$order/release")
            put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 40, TOOK))
            val body = mapOf(
                "pieceIndex" to 0,
                "stepIndex" to 0,
                "quantity" to 0,
                "excess" to 5,
                "excessTo" to "stock",
                "consumption" to used,
                TOOK,
            )
            putting("$order/reports/${UUID.randomUUID()}", body)
        }
        val waiting = "$base/${UUID.randomUUID()}"
        put(waiting, mapOf("productId" to product, "version" to 1, "quantity" to 2))
        val opening = mapOf("kind" to "opening", "quantity" to 3, "reason" to "Inventário", "stage" to "Corte")
        val moves = "$unitPath/stock/parts/$wheel/movements"
        val statuses = race(*excess.toTypedArray(), putting("$waiting/release"), putting("$moves/${UUID.randomUUID()}", opening))
        assertEquals(listOf(200, 200, 200, 200), statuses)
        val allocated = db.queryForList("select quantity from piece_movement where plant_id=? and kind='allocate'", Int::class.java, plant)
        assertEquals(8, allocated.sumOf { it ?: 0 })
        val cut = get("$unitPath/stock/parts/$wheel")["stages"].single { it["stage"].stringValue() == "Corte" }
        assertEquals(listOf(5L, 5L), listOf(cut["physical"].longValue(), cut["free"].longValue()))
        assertEquals("8", get("$waiting/execution")["pieces"].single()["steps"][1]["fromStock"].stringValue())
        assertTrue(get("$unitPath/stock/materials/$material")["physical"].stringValue().toBigDecimal().signum() > 0)
    }

    /** Quem tem `stock.write`, sem ser administrador, lança peças (ADR 0017). */
    private val stockKeeper by lazy {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Estoque")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, id)
        for (key in listOf("stock.open", "stock.write")) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, id, key)
        }
        jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    }

    /**
     * O lançamento de quem cuida do estoque e a separação travam a mesma conta da peça: só um leva a última peça livre. A OS de
     * 2 kits guarda a pronta do inventário (A2-26) e perde a outra no corte, e a achada fica livre;
     * a separação dos 2 kits precisa das duas.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
        "PUT /api/units/{plant}/planning/orders/{id}/separations/{key}",
    )
    fun aMoveAndASeparationCannotTakeTheLastFreePartTwice() {
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publish(GroupId(group), product, draft.id, draft.revision, Actor("teste", "Direção"), PlantId("eduk"))
        val part = "$unitPath/stock/parts/$wheel"
        put("$part/movements/${UUID.randomUUID()}", mapOf("kind" to "opening", "quantity" to 1, "reason" to "Última peça"))
        val id = UUID.randomUUID()
        put("$base/$id", mapOf("productId" to product, "version" to 1, "quantity" to 2))
        put("$base/$id/release")
        val lost = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 0, "lost" to 1, TOOK)
        put("$base/$id/reports/${UUID.randomUUID()}", lost)
        put("$part/movements/${UUID.randomUUID()}", mapOf("kind" to "gain", "quantity" to 1, "reason" to "Achada"))
        assertEquals(1, get(part)["free"].intValue())
        val body = json.writeValueAsString(mapOf("kind" to "assembly", "quantity" to 1, "reason" to "Avulsa"))
        val assembly = Command(HttpMethod.PUT, "$part/movements/${UUID.randomUUID()}", body, stockKeeper)
        val separation = putting("$unitPath/planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 2))
        assertEquals(listOf(200, 409), race(assembly, separation))
        assertEquals(0, get(part)["free"].intValue())
    }

    /**
     * A separação de uma OS é cancelada enquanto outra, que precisa da mesma peça, é liberada. Os dois comandos travam a conta da
     * peça, e em qualquer ordem ela chega à segunda: ou a liberação já a encontra livre, ou a oferta do cancelamento encontra a OS.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/planning/orders/{id}/separations/{key}/cancellation",
        "PUT /api/units/{plant}/production-orders/{id}/release",
    )
    fun aCancelledSeparationAndAReleaseNeverLeaveThePartIdle() = freedPartNeverIdle { _, separation ->
        putting("$separation/cancellation")
    }

    /** O mesmo com o encerramento da OS que tem a separação em aberto. */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/closure",
        "PUT /api/units/{plant}/production-orders/{id}/release",
    )
    fun aClosedOrderAndAReleaseNeverLeaveThePartIdle() = freedPartNeverIdle { order, _ ->
        putting("$order/closure", mapOf("reason" to "Lote encerrado"))
    }

    /** O comando de [freeing], que solta a única peça separada de uma OS, contra a liberação de outra que precisa dela. */
    private fun freedPartNeverIdle(freeing: (order: String, separation: String) -> Command) {
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publish(GroupId(group), product, draft.id, draft.revision, Actor("teste", "Direção"), PlantId("eduk"))
        val lost = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 0, "lost" to 1, TOOK)
        val found = mapOf("kind" to "gain", "quantity" to 1, "reason" to "Achada")
        // O encerramento lê as separações três vezes: da OS que encerra, das em andamento e da que recebe a oferta (ADR 0044). Com
        // uma só em andamento, as três têm o mesmo texto e parâmetros diferentes, acima do `REPEAT_MAX` do QueryLog.
        repeat(2) { put("$base/${released(product, 1)}/reports/${UUID.randomUUID()}", lost) }
        repeat(ROUNDS) { round ->
            val first = released(product, 1)
            put("$base/$first/reports/${UUID.randomUUID()}", lost)
            put("$unitPath/stock/parts/$wheel/movements/${UUID.randomUUID()}", found)
            val separation = separation(first)
            put(separation, mapOf("quantity" to 1))
            val second = "$base/${UUID.randomUUID()}"
            put(second, mapOf("productId" to product, "version" to 1, "quantity" to 1))
            assertEquals(listOf(200, 200), race(freeing("$base/$first", separation), putting("$second/release")), "rodada $round")
            assertEquals(0, get("$unitPath/stock/parts/$wheel")["free"].intValue(), "rodada $round")
        }
    }

    /** Das 8 que a OS aberta guarda, duas perdas de 5 ao mesmo tempo não levam 10: a segunda é recusada, e 3 seguem com a OS. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}")
    fun rivalLossesNeverTakeMoreThanTheOrderKeeps() {
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), emptyList()))
        sheets.publish(GroupId(group), product, draft.id, draft.revision, Actor("teste", "Direção"), PlantId("eduk"))
        val order = released(product, 8)
        put("$base/$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 8, TOOK))
        val part = "$unitPath/stock/parts/$wheel"
        val loss = mapOf("kind" to "loss", "quantity" to 5, "reason" to "Quebrou", "orderId" to order)
        assertEquals(listOf(200, 409), race(*List(2) { putting("$part/movements/${UUID.randomUUID()}", loss) }.toTypedArray()))
        assertEquals(listOf(3, 3, 0), get(part).let { detail -> listOf("physical", "reserved", "free").map { detail[it].intValue() } })
    }

    /** Kit de produtos (ADR 0028): a Bandana com [stock] no inventário inicial e o Kit Ninja, com uma dela e uma etapa. */
    private fun bundle(stock: Int): Pair<UUID, UUID> {
        val bandana = item(Kind.PRODUCT, "Bandana")
        val kit = catalog.save(
            GroupId(group),
            Kind.PRODUCT,
            ItemInput(UUID.randomUUID().toString(), "Kit Ninja", "contagem", isBundle = true),
            null,
        ).id
        put("$unitPath/sales/products/$bandana/opening/${UUID.randomUUID()}", mapOf("quantity" to stock))
        val sheet =
            Sheet(emptyList(), emptyList(), productSteps = listOf(RouteStep("Embalagem")), bundleLines = listOf(BundleLine(bandana, 1)))
        val loose = Sheet(listOf(PieceLine(item(Kind.PART, "Tira"), 1, listOf(RouteStep("Corte")))), emptyList())
        for ((product, body) in listOf(bandana to loose, kit to sheet)) {
            val draft = sheets.create(GroupId(group), product, body)
            sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        }
        return bandana to kit
    }

    private fun released(product: UUID, quantity: Int) = UUID.randomUUID().also {
        put("$base/$it", mapOf("productId" to product, "version" to 1, "quantity" to quantity))
        put("$base/$it/release")
    }

    private fun separation(order: UUID) = "$unitPath/planning/orders/$order/separations/${UUID.randomUUID()}"

    /** A Bandana com [stock] no inventário inicial e uma OS liberada de 1 kit dela por chave. */
    private fun bundleOrders(stock: Int, orders: Int): Pair<UUID, List<String>> {
        val (bandana, kit) = bundle(stock)
        return bandana to List(orders) { separation(released(kit, 1)) }
    }

    private fun available(product: UUID) = get("$unitPath/sales/products").values().single {
        it["productId"].stringValue() == product.toString()
    }["balance"]["available"].intValue()

    /** A separação do kit e a venda travam a mesma conta de acabados: só uma leva a última Bandana. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/planning/orders/{id}/separations/{key}", "PUT /api/units/{plant}/sales/{id}")
    fun aBundleSeparationAndASaleCannotTakeTheLastProductTwice() {
        val (bandana, separations) = bundleOrders(1, 1)
        val sale = putting("$unitPath/sales/${UUID.randomUUID()}", sale(1) + ("productId" to bandana))
        assertEquals(listOf(200, 409), race(putting(separations.single(), mapOf("quantity" to 1)), sale))
        assertEquals(0, available(bandana))
    }

    /** Duas OS de kit disputam a última Bandana: só uma separação a leva. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/planning/orders/{id}/separations/{key}")
    fun twoBundleSeparationsCannotTakeTheLastProductTwice() {
        val (bandana, separations) = bundleOrders(1, 2)
        assertEquals(listOf(200, 409), race(*separations.map { putting(it, mapOf("quantity" to 1)) }.toTypedArray()))
        assertEquals(0, available(bandana))
    }

    /** Duas OS usam os dois materiais, e cada uma encerra com a perda de um: as duas travam as contas na mesma ordem. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/closure")
    fun closuresWithCrossedLossesNeverDeadlock() {
        val family = item(Kind.CATEGORY, "Madeira")
        val materials = listOf("Placa", "Cola").map { item(Kind.MATERIAL, it, family, unit) }
        for (material in materials) {
            put("$unitPath/stock/materials/$material/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "1000"))
        }
        val sheet = Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), materials.map { MaterialLine(it, unit, BigDecimal.ONE) })
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        repeat(ROUNDS) { round ->
            val closures = materials.map { lost ->
                val losses = listOf(mapOf("materialId" to lost, "quantity" to "1"))
                putting("$base/${released(product, 1)}/closure", mapOf("reason" to "Fim do lote", "materials" to losses))
            }
            assertEquals(listOf(200, 200), race(*closures.toTypedArray()), "rodada $round")
        }
        for (material in materials) {
            val balance = get("$unitPath/stock/materials/$material")
            assertEquals(listOf("980", "980"), listOf("physical", "available").map { balance[it].stringValue() })
        }
    }

    /**
     * O encerramento trava a conta da Placa e abre a da Cola, que ainda não existe na fábrica; as compras da Placa travam a
     * fábrica e depois a conta dela. São as mesmas travas em ordens opostas: ninguém espera em círculo, e cada comando grava.
     */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/closure", "PUT /api/units/{plant}/purchases/{id}")
    fun openingAMissingAccountNeverDeadlocks() {
        val family = item(Kind.CATEGORY, "Madeira")
        val board = item(Kind.MATERIAL, "Placa", family, unit)
        put("$unitPath/stock/materials/$board/opening/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "1000"))
        val purchase = mapOf(
            "materialId" to board,
            "unitId" to unit,
            "quantity" to "1",
            "amount" to "12",
            "date" to "2026-11-27",
            "supplier" to "Fornecedor",
        )
        repeat(ROUNDS) { round ->
            val glue = item(Kind.MATERIAL, "Cola $round", family, unit)
            val used = listOf(board, glue).map { MaterialLine(it, unit, BigDecimal.ONE) }
            val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), used))
            val version = sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
            val order = "$base/${UUID.randomUUID()}"
            put(order, mapOf("productId" to product, "version" to version, "quantity" to 1))
            put("$order/release", mapOf("withShortage" to true))
            val losses = listOf(board, glue).map { mapOf("materialId" to it, "quantity" to "1") }
            val closure = putting("$order/closure", mapOf("reason" to "Fim do lote", "materials" to losses))
            val purchases = List(3) { putting("$unitPath/purchases/${UUID.randomUUID()}", purchase) }
            assertEquals(List(4) { 200 }, race(closure, *purchases.toTypedArray()), "rodada $round")
            assertEquals("-1", get("$unitPath/stock/materials/$glue")["physical"].stringValue(), "rodada $round")
        }
        assertEquals("${1000 + ROUNDS * 2}", get("$unitPath/stock/materials/$board")["physical"].stringValue())
    }

    /** Espera o comando de [running] parar numa instrução com o texto [sql]; a conta da API vê as próprias sessões. */
    private fun awaitSessionAt(sql: String, running: CompletableFuture<*>) {
        val sessions = "select info from information_schema.processlist where info is not null and id<>connection_id()"
        val stopped = "select count(*) from information_schema.processlist where info like ? and id<>connection_id()"
        val report = { "ninguém parou em $sql: $running, sessões em ${db.queryForList(sessions, String::class.java)}" }
        assertTimeoutPreemptively(Duration.ofSeconds(10), report) {
            while (count(stopped, "%$sql%") == 0) {
                check(!running.isDone) { "O comando terminou sem parar em $sql: ${running.get()}" }
                Thread.sleep(POLL_MILLIS)
            }
        }
    }

    /**
     * A compra em andamento já travou a conta da Placa. O apontamento e o encerramento esperam por ela e gravam o custo médio que
     * a conta: lido antes da trava, ele seria o de antes da compra.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}",
        "PUT /api/units/{plant}/production-orders/{id}/closure",
    )
    fun theAverageCostCountsThePurchaseThatHeldTheMaterial() {
        val board = plate()
        val sheet = Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))), listOf(MaterialLine(board, unit, BigDecimal.ONE)))
        val draft = sheets.create(GroupId(group), product, sheet)
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        fun buy(quantity: String, amount: String) = put(
            "$unitPath/purchases/${UUID.randomUUID()}",
            mapOf(
                "materialId" to board,
                "unitId" to unit,
                "quantity" to quantity,
                "amount" to amount,
                "date" to "2026-11-27",
                "supplier" to "Fornecedor",
            ),
        )
        fun costBehind(command: Command, table: String, quantity: String, amount: String): String {
            val waiting = transaction.execute {
                buy(quantity, amount)
                CompletableFuture.supplyAsync { race(command) }.also { awaitSessionAt("from stock_account%for update", it) }
            }
            assertEquals(listOf(200), checkNotNull(waiting).get(20, TimeUnit.SECONDS))
            val cost = db.one("select unit_cost from $table where plant_id=?", BigDecimal::class.java, plant)
            return cost.stripTrailingZeros().toPlainString()
        }
        buy("10", "10")
        val order = "$base/${released(product, 2)}"
        val used = listOf(mapOf("materialId" to board, "quantity" to "1"))
        val report = putting("$order/reports/${UUID.randomUUID()}", cutStep + mapOf("quantity" to 1, "consumption" to used, TOOK))
        val closure = putting("$order/closure", mapOf("reason" to "Fim do lote", "materials" to used))
        assertEquals("2", costBehind(report, "production_report_material", "10", "30"))
        assertEquals("4", costBehind(closure, "production_closure_material", "20", "120"))
    }

    /** A página de OS sai de um instante só: a conferência gravada depois da leitura das OS fica para a próxima. */
    @Test fun aPageOfOrdersIsReadInOneInstant() {
        publish()
        val order = UUID.fromString(finishedOrder(2).substringAfterLast('/'))
        fun checked() = get(base)["items"].values().single()["checked"].intValue()
        val page = schemaOwner().execute(
            ConnectionCallback { connection ->
                val owner = JdbcTemplate(SingleConnectionDataSource(connection, true))
                owner.execute("lock tables finished_kit_receipt write")
                CompletableFuture.supplyAsync { checked() }.also {
                    awaitSessionAt("from finished_kit_receipt", it)
                    owner.update(
                        """insert into finished_kit_receipt(plant_id,order_id,request_id,quantity,effective_quantity,actor_name,
                        actor_subject,actor_issuer) values(?,?,uuid(),1,1,'Direção','teste','teste')""",
                        plant,
                        order,
                    )
                    owner.execute("unlock tables")
                }
            },
        )
        assertEquals(listOf(0, 1), listOf(checkNotNull(page).get(20, TimeUnit.SECONDS), checked()))
    }

    /**
     * Na troca de versão, a anterior ainda trava a linha de `plant`. As duas travas se excluem, com a linha de `plant_lock` nova
     * (1ª volta) ou já gravada (2ª), porque a chave estrangeira confere `plant` antes (ADR 0042).
     */
    @Test
    fun thePlantLockExcludesTheVersionThatLocksThePlantRow() {
        val previous = "select id from plant where id=? for update nowait"
        repeat(2) { round ->
            transaction.executeWithoutResult {
                plants.lock(PlantId(plant))
                val refused = CompletableFuture.supplyAsync {
                    assertThrows<DataAccessException> { transaction.execute { db.queryForList(previous, String::class.java, plant) } }
                }.get(20, TimeUnit.SECONDS)
                assertEquals(LOCKED_ROW, (refused.rootCause as SQLException).errorCode, "volta $round")
            }
        }
        assertEquals(listOf(plant), db.queryForList(previous, String::class.java, plant))
    }

    /**
     * A Roda pronta que chega completa o kit de uma OS: baixa a caixa e poupa a placa. Ao mesmo tempo, outras OS com os dois
     * materiais encerram. A corrida só exercita o caminho: quem prova a ordem das travas dele é o `LockOrder`, ao fim da classe,
     * porque a reserva da peça roda depois do commit da entrada e quase nunca encontra os encerramentos. Como a entrada responde
     * 200 de qualquer jeito, o saldo dos dois materiais diz, a cada rodada, se a peça chegou à OS.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/stock/parts/{partId}/movements/{key}",
        "PUT /api/units/{plant}/production-orders/{id}/closure",
    )
    fun aReadyPartAndClosuresOfTheSameMaterialsNeverDeadlock() {
        val family = item(Kind.CATEGORY, "Madeira")
        for (name in listOf("Material A", "Material B")) {
            val opening = "$unitPath/stock/materials/${item(Kind.MATERIAL, name, family, unit)}/opening/${UUID.randomUUID()}"
            put(opening, mapOf("unitId" to unit, "quantity" to "1000"))
        }
        val byId = "select id from item where group_id=? and kind='material' order by id"
        val (box, board) = db.query(byId, { row, _ -> row.getObject(1, UUID::class.java) }, group)
        val author = Actor("teste", "Direção")
        val cut = listOf(RouteStep("Corte"))
        fun line(material: UUID) = MaterialLine(material, unit, BigDecimal.ONE)
        val part = parts.create(GroupId(group), wheel, PartSheet(listOf(PartInput(board, unit, BigDecimal.ONE)), cut))
        parts.publish(GroupId(group), wheel, part.id, part.revision, author, PlantId("eduk"))
        val kit = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(wheel, 1)), listOf(line(box))))
        sheets.publish(GroupId(group), product, kit.id, kit.revision, author, PlantId("eduk"))
        val other = item(Kind.PRODUCT, "Caixa de ferramentas")
        val pieces = listOf(PieceLine(item(Kind.PART, "Lateral"), 1, cut))
        val draft = sheets.create(GroupId(group), other, Sheet(pieces, listOf(line(box), line(board))))
        sheets.publishIn(db, plant, GroupId(group), other, draft, draft.revision, author)
        fun balances() = listOf(box, board).map { material ->
            get("$unitPath/stock/materials/$material").let { balance -> listOf("physical", "available").map { balance[it].stringValue() } }
        }
        repeat(ROUNDS) { round ->
            released(product, 1)
            val closures = List(3) { putting("$base/${released(other, 1)}/closure", mapOf("reason" to "Fim do lote")) }
            val gain = mapOf("kind" to "gain", "quantity" to 1, "reason" to "Achada")
            val arrival = putting("$unitPath/stock/parts/$wheel/movements/${UUID.randomUUID()}", gain)
            assertEquals(List(4) { 200 }, race(arrival, *closures.toTypedArray()), "rodada $round")
            assertEquals(listOf(List(2) { "${999 - round}" }, List(2) { "1000" }), balances(), "rodada $round")
        }
    }

    /** A recontagem de uma OS e a conferência de outra do mesmo kit mexem no saldo do kit e no do produto dele, na mesma ordem. */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/production-orders/{id}/corrections/{key}",
        "PUT /api/units/{plant}/production-orders/{id}/finished-receipts/{requestId}",
    )
    fun aRecountAndACheckOfABundleNeverDeadlock() {
        val (bandana, kit) = bundle(2 * ROUNDS)
        val (recounted, checked) = List(2) {
            val order = released(kit, ROUNDS)
            put(separation(order), mapOf("quantity" to ROUNDS))
            put("$base/$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to ROUNDS, TOOK))
            "$base/$order"
        }
        fun check(order: String, receipt: UUID) = putting("$order/finished-receipts/$receipt", mapOf("quantity" to 1))
        val receipts = List(ROUNDS) { UUID.randomUUID() }
        for (receipt in receipts) assertEquals(listOf(200), race(check(recounted, receipt)))
        receipts.forEachIndexed { round, receipt ->
            val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 0, "reason" to "Recontagem física")
            val correction = putting("$recounted/corrections/${UUID.randomUUID()}", recount)
            assertEquals(listOf(200, 200), race(correction, check(checked, UUID.randomUUID())), "rodada $round")
        }
        assertEquals(listOf(ROUNDS, 0), listOf(available(kit), available(bandana)))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/purchases/{id}", "PUT /api/units/{plant}/purchases/{id}/reversal")
    fun aRepeatedPurchaseIsRecordedAndReversedOnce() {
        val material = plate()
        val purchase = "$unitPath/purchases/${UUID.randomUUID()}"
        val body = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "120",
            "date" to "2026-11-27",
            "supplier" to "Fornecedor",
        )
        assertEquals(listOf(200, 200), twice(putting(purchase, body)))
        assertEquals(listOf(200, 200), twice(putting("$purchase/reversal")))
        val balance = get("$unitPath/stock/materials/$material")
        assertEquals(listOf("0", "2"), listOf(balance["physical"].stringValue(), balance["movements"].size().toString()))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/sales/products/{product}/opening/{id}",
        "PUT /api/units/{plant}/sales/products/{product}/opening/correction",
        "PUT /api/units/{plant}/sales/{id}/dispatches/{dispatch}/adjustments/{event}",
    )
    fun kitOpeningsCorrectionsAndCreditsOfASaleRaceSafely() {
        publish()
        val sales = "$unitPath/sales"
        val opening = "$sales/products/$product/opening"
        assertEquals(listOf(200, 409), race(*List(2) { putting("$opening/${UUID.randomUUID()}", mapOf("quantity" to 30)) }.toTypedArray()))
        assertEquals(listOf(200, 200), twice(putting("$opening/correction", mapOf("quantity" to 20, "reason" to "Recontagem"))))
        assertEquals(1, audits("stock.opening.correct"))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, sale(10))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 10))
        val credit = mapOf("date" to "2026-11-26", "quantity" to 6, "reason" to "Estorno comercial")
        assertEquals(listOf(200, 409), race(*List(2) { putting("$dispatch/adjustments/${UUID.randomUUID()}", credit) }.toTypedArray()))
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/stock/materials/{materialId}/receipts/{requestId}")
    fun aRepeatedReceiptEntersTheStockOnce() {
        val material = plate()
        val receipt =
            putting("$unitPath/stock/materials/$material/receipts/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "7"))
        assertEquals(listOf(200, 200), twice(receipt))
        val balance = get("$unitPath/stock/materials/$material")
        assertEquals(listOf("7", "1"), listOf(balance["physical"].stringValue(), balance["movements"].size().toString()))
    }

    /**
     * Dois administradores ajustam o mesmo saldo a partir do mesmo número: um vale e o outro confere de novo. O mesmo ajuste enviado
     * duas vezes vale uma. Nos três saldos: o do material, o da peça e o do produto.
     */
    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/stock/materials/{materialId}/adjustments/{requestId}",
        "PUT /api/units/{plant}/stock/parts/{partId}/adjustments/{key}",
        "PUT /api/units/{plant}/stock/products/{productId}/adjustments/{key}",
    )
    fun rivalAdjustmentsOfTheSameBalanceHaveOneWinner() {
        val material = plate()
        put("$unitPath/stock/materials/$material/receipts/${UUID.randomUUID()}", mapOf("unitId" to unit, "quantity" to "10"))
        val opening = mapOf("kind" to "opening", "quantity" to 10, "reason" to "Contagem")
        put("$unitPath/stock/parts/$wheel/movements/${UUID.randomUUID()}", opening)
        put("$unitPath/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        fun weighed(current: Int, target: Int) = mapOf("current" to "$current", "target" to "$target", "unitId" to unit)
        fun counted(current: Int, target: Int) = mapOf("current" to current, "target" to target)
        for ((path, body) in listOf("materials/$material" to ::weighed, "parts/$wheel" to ::counted, "products/$product" to ::counted)) {
            val balance = "$unitPath/stock/$path"
            fun adjustment(current: Int, target: Int) = putting("$balance/adjustments/${UUID.randomUUID()}", body(current, target))
            fun physical() = get(balance)["physical"].asString().toInt()
            assertEquals(listOf(204, 409), race(adjustment(10, 7), adjustment(10, 12)), path)
            val won = physical()
            assertTrue(won == 7 || won == 12, "$path: $won")
            assertEquals(listOf(204, 204), twice(adjustment(won, 20)), path)
            assertEquals(20, physical(), path)
        }
        assertEquals(6, audits("stock.adjust"))
    }

    private val administration = "$unitPath/user-administration"

    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/user-administration/sectors",
        "PUT /api/units/{plant}/user-administration/sectors/{id}",
        "DELETE /api/units/{plant}/user-administration/sectors/{id}",
    )
    fun sectorsRaceToOneNameOneMarkAndOneRemoval() {
        val created = listOf("Acabamento", "acabamento").map { posting("$administration/sectors", mapOf("name" to it)) }
        assertEquals(listOf(200, 409), race(*created.toTypedArray()))
        val sector = "$administration/sectors/acabamento"
        assertEquals(listOf(200, 200), twice(putting(sector, mapOf("productionStep" to false, "revision" to 1))))
        val fields = listOf(mapOf("kind" to "info", "name" to "Cor"))
        val edits = listOf(mapOf("productionStep" to true), mapOf("parameters" to fields)).map { putting(sector, it + ("revision" to 2)) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(204, 404), twice(deleting(sector)))
        assertEquals(0, count("select count(*) from sector where plant_id=?", plant))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/user-administration/profiles",
        "PUT /api/units/{plant}/user-administration/profiles/{id}",
        "DELETE /api/units/{plant}/user-administration/profiles/{id}",
    )
    fun profilesRaceToOneNameOneRevisionAndOneRemoval() {
        val ids = List(2) { UUID.randomUUID() }
        val created = ids.map {
            posting(
                "$administration/profiles",
                mapOf(
                    "id" to it,
                    "name" to "Fiscal",
                    "scope" to "unit",
                    "rights" to listOf("orders.open"),
                ),
            )
        }
        assertEquals(listOf(200, 409), race(*created.toTypedArray()))
        val id = ids.single { count("select count(*) from access_profile where id=?", it) == 1 }
        val profile = "$administration/profiles/$id"
        val edits = listOf("Fiscal A", "Fiscal B").map {
            putting(
                profile,
                mapOf(
                    "name" to it,
                    "scope" to "unit",
                    "rights" to listOf("orders.open"),
                    "revision" to 1,
                ),
            )
        }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(204, 404), twice(deleting("$profile?revision=2")))
    }

    @Test
    @Tag("concurrency")
    @Races("DELETE /api/units/{plant}/user-administration/teams/{id}")
    fun aTeamIsRemovedOnce() {
        assertEquals(listOf(200), race(posting("$administration/sectors", mapOf("name" to "Corte"))))
        val team = UUID.randomUUID()
        val form = mapOf(
            "id" to team,
            "name" to "Equipe de corte",
            "sectorId" to "corte",
            "rights" to emptyList<String>(),
            "memberIds" to emptyList<String>(),
        )
        assertEquals(listOf(200), race(posting("$administration/teams", form)))
        assertEquals(listOf(204, 404), twice(deleting("$administration/teams/$team?revision=1")))
    }

    @Test
    @Tag("concurrency")
    @Races(
        "POST /api/units/{plant}/user-administration/people",
        "PUT /api/units/{plant}/user-administration/people/{id}",
        "DELETE /api/units/{plant}/user-administration/people/{id}",
    )
    fun peopleRaceToOneLoginOneRevisionAndOneRemoval() {
        val keys = List(2) { UUID.randomUUID() }
        val login = "corrida.${account.toString().take(8)}"
        val password = "temporaria-local-1234"
        val ids = keys.map { personId(GroupId(group), it) }
        ids.forEach { `when`(identity.provision(issuer, it, login, "Maria", password)).thenReturn(it.toString()) }
        fun person(key: UUID, name: String, revision: Int) = mapOf(
            "id" to key,
            "login" to login,
            "name" to name,
            "administrator" to false,
            "revision" to revision,
            "teamIds" to emptyList<String>(),
            "rules" to emptyList<String>(),
        )
        val created = keys.map { posting("$administration/people", person(it, "Maria", 0) + ("temporaryPassword" to password)) }
        assertEquals(listOf(200, 409), race(*created.toTypedArray()))
        val winner = keys.indices.single { count("select count(*) from account where id=?", ids[it]) == 1 }
        val path = "$administration/people/${ids[winner]}"
        val edits = listOf("Maria A", "Maria B").map { putting(path, person(keys[winner], it, 1)) }
        assertEquals(listOf(200, 409), race(*edits.toTypedArray()))
        assertEquals(listOf(204, 404), twice(deleting("$path?revision=2")))
    }

    /** Toda unidade mantém um administrador: os dois únicos largam o papel ao mesmo tempo, e um fica. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/user-administration/people/{id}")
    fun rivalAdministratorsNeverDropEachOther() {
        val rival = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            rival,
            group,
            issuer,
            rival.toString(),
            "Direção de teste",
        )
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, rival)
        val drops = listOf(account, rival).map { person ->
            putting("$administration/people/$person", mapOf("name" to "Direção de teste", "administrator" to false, "revision" to 0))
                .copy(actor = jwt().jwt { it.subject(person.toString()).issuer(issuer) })
        }
        assertEquals(listOf(200, 409), race(*drops.toTypedArray()))
        assertEquals(1, count("select count(*) from user_policy where plant_id=? and not administrator", plant))
    }
}

/** Quantas vezes a corrida que só às vezes se encontra é repetida. */
private const val ROUNDS = 20

/** O intervalo entre duas olhadas nas sessões do banco. */
private const val POLL_MILLIS = 20L

/** O erro do MariaDB para a linha que outra transação trava (`ER_LOCK_WAIT_TIMEOUT`). */
private const val LOCKED_ROW = 1205
