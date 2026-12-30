package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.application.PartMoved
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** O estoque de peças no Estoque: saldo com a origem do físico, histórico por peça e quem lança em cada saldo do Estoque. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class PartStockTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
) {
    private val account = UUID.randomUUID()
    private val group = "parts-group-$account"
    private val plant = "parts-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    private val admin = user(account)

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

    private fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null): UUID = catalog.save(
        GroupId(group),
        kind,
        ItemInput(UUID.randomUUID().toString(), name, "contagem", categoryId = category, unitId = unit),
        null,
    ).id
    private val village by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val parts = "/api/units/$plant/stock/parts"

    /** Conta gerenciada da fábrica com as [keys] liberadas na unidade inteira; no [administrator], negadas. */
    private fun person(vararg keys: String, administrator: Boolean = false): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Pessoa")
        db.update("insert into user_policy(plant_id,account_id,administrator) values(?,?,?)", plant, id, administrator)
        val decision = if (administrator) "deny" else "allow"
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,?)", plant, id, key, decision)
        }
        return user(id)
    }

    private fun put(path: String, body: Any? = null, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.put(path) {
            with(actor)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun move(part: UUID, kind: String, n: Int, key: UUID = UUID.randomUUID(), origin: UUID? = null, status: Int = 200) =
        put("$parts/$part/movements/$key", mapOf("kind" to kind, "quantity" to n, "reason" to "Contagem", "origin" to origin), status)

    private fun balance(detail: JsonNode, vararg fields: String) = fields.map { detail[it].longValue() }

    /** ADR 0017: quem tem `stock.write` lança, como o administrador; só `stock.open` ou só o Planejamento, não. */
    @Test fun stockWritersAndAdministratorsMovePartsAndReadersSeeThem() {
        val opening = mapOf("kind" to "opening", "quantity" to 20, "reason" to "Contagem")
        val path = "$parts/$chalet/movements/${UUID.randomUUID()}"
        put(path, opening, 403, person("stock.open"))
        put(path, opening, 403, person("planning.open", "planning.write"))
        assertEquals(listOf(20L, 20L), balance(put(path, opening), "physical", "free"))
        assertEquals(listOf(20L, 20L), balance(put(path, opening), "physical", "free"))
        val loss = mapOf("kind" to "loss", "quantity" to 1, "reason" to "Quebrou")
        assertEquals(listOf(19L), balance(put("$parts/$chalet/movements/${UUID.randomUUID()}", loss), "physical"))
        val writer = person("stock.open", "stock.write")
        assertEquals(listOf(18L), balance(put("$parts/$chalet/movements/${UUID.randomUUID()}", loss, actor = writer), "physical"))
        assertEquals(listOf(18L), balance(get("$parts/$chalet", actor = person("stock.open")), "physical"))
        get("$parts/${UUID.randomUUID()}", 404)
        put("$parts/${UUID.randomUUID()}/movements/${UUID.randomUUID()}", opening, 404)
    }

    /** Quem lança no estoque e vende, com os dois módulos inteiros e sem administração: só a contagem lhe é recusada (ADR 0054). */
    private val keeper by lazy {
        person(
            "stock.open",
            "stock.write",
            "stock.data.costs",
            "stock.data.people",
            "sales.open",
            "sales.data.prices",
            "sales.data.margin",
            "sales.data.people",
        )
    }

    private fun send(
        kind: String,
        n: Int,
        origin: UUID? = null,
        status: Int = 200,
        actor: RequestPostProcessor = keeper,
        part: UUID = chalet,
    ) = UUID.randomUUID().also { key ->
        val body = mapOf("kind" to kind, "quantity" to n, "reason" to "Contagem", "origin" to origin)
        put("$parts/$part/movements/$key", body, status, actor)
    }

    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private val family by lazy { item(Kind.CATEGORY, "Madeira") }

    private fun material(name: String) = "/api/units/$plant/stock/materials/${item(Kind.MATERIAL, name, family, unit)}"

    private fun enter(path: String, kind: String, body: Map<String, Any>, status: Int = 200, actor: RequestPostProcessor = keeper) =
        UUID.randomUUID().also { put("$path/$kind/$it", body, status, actor) }

    private fun amount(quantity: String) = mapOf("unitId" to unit, "quantity" to quantity)

    private fun undo(source: UUID) = mapOf("sourceId" to source)

    private val finishedOpening get() = "/api/units/$plant/sales/products/$village/opening/${UUID.randomUUID()}"

    @Test fun onlyTheAdministratorCountsAndAdjustsParts() {
        val opening = send("opening", 20, actor = admin)
        send("reversal", 3, send("loss", 3))
        send("assembly", 1)
        assertEquals(listOf(19L), balance(get("$parts/$chalet"), "physical"))
        assertAll(
            { send("opening", 5, status = 403, part = item(Kind.PART, "Casinha Branca")) },
            { send("reversal", 20, opening, 403) },
            { put("$parts/$chalet/adjustments/${UUID.randomUUID()}", mapOf("current" to 19, "target" to 5), 403, keeper) },
        )
        put("$parts/$chalet/adjustments/${UUID.randomUUID()}", mapOf("current" to 19, "target" to 21), 204)
        send("reversal", 20, opening, actor = admin)
    }

    @Test fun onlyTheAdministratorCountsMaterials() {
        val board = material("Placa de MDF")
        val opening = enter(board, "opening", amount("10"), actor = admin)
        enter(board, "reversals", undo(enter(board, "receipts", amount("5"))))
        assertEquals("10", get(board)["physical"].stringValue())
        assertAll(
            { enter(material("Placa de pinus"), "opening", amount("10"), 403) },
            { enter(board, "reversals", undo(opening), 403) },
        )
        enter(board, "reversals", undo(opening), actor = admin)
    }

    @Test fun onlyTheAdministratorCountsFinishedProducts() {
        put(finishedOpening, mapOf("quantity" to 5), 403, keeper)
        assertEquals(5L, put(finishedOpening, mapOf("quantity" to 5))["physical"].longValue())
    }

    /** O pedido que não é estorno de um lançamento da própria conta recebe a recusa do dado, e não a de permissão. */
    @Test fun theReversalWithoutAValidOriginIsRefusedForItsData() {
        val opening = send("opening", 20, actor = admin)
        val undone = send("reversal", 3, send("loss", 3))
        val board = material("Placa de MDF")
        enter(board, "opening", amount("10"), actor = admin)
        val returned = enter(board, "reversals", undo(enter(board, "receipts", amount("5"))))
        assertAll(
            { send("reversal", 3, UUID.randomUUID(), 409) },
            { send("reversal", 3, undone, 409) },
            { send("reversal", 20, opening, 409, part = item(Kind.PART, "Casinha Branca")) },
            { send("loss", 1, opening, 400) },
            { enter(board, "reversals", undo(UUID.randomUUID()), 404) },
            { enter(board, "reversals", undo(returned), 409) },
        )
    }

    @Test fun theAdministratorCountsEvenWithStockAndSalesDenied() {
        val manager = person("stock.open", "stock.write", "sales.open", "sales.stock.unit", administrator = true)
        send("opening", 20, actor = manager)
        enter(material("Placa de MDF"), "opening", amount("10"), actor = manager)
        put(finishedOpening, mapOf("quantity" to 5), actor = manager)
    }

    private fun publish(product: UUID, perKit: Int, output: StockOutput? = null) {
        val draft = sheets.create(
            GroupId(group),
            product,
            Sheet(listOf(PieceLine(chalet, perKit, listOf(RouteStep("Corte")))), emptyList(), output),
        )
        sheets.publish(GroupId(group), product, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    /**
     * Foco de revisão 1: a desativada com movimento na fábrica fica, na lista e no detalhe, mesmo com o saldo zerado; a
     * desativada sem movimento some; a ativa sem movimento entra com zero.
     */
    @Test fun listsEveryActivePartAndThoseWithStock() {
        publish(village, 1)
        val casinha = item(Kind.PART, "Casinha Branca")
        val stocked = item(Kind.PART, "Beiral Antigo")
        val emptied = item(Kind.PART, "Porta Antiga")
        val gone = item(Kind.PART, "Telhado Antigo")
        move(stocked, "opening", 5)
        move(emptied, "opening", 5)
        move(emptied, "loss", 5)
        for (inactive in listOf(stocked, emptied, gone)) db.update("update item set active=false where id=?", inactive)
        val rows = get(parts).toList()
        assertEquals(listOf("Beiral Antigo", "Casinha Branca", "Chalé A Branca", "Porta Antiga"), rows.map { it["name"].stringValue() })
        assertEquals(listOf(5L, 0L, 0L, 0L), rows.map { it["physical"].longValue() })
        assertEquals(listOf(5L, 0L, 0L, 0L), rows.map { it["free"].longValue() })
        assertEquals(casinha.toString(), rows[1]["partId"].stringValue())
        assertTrue(rows[0]["usedIn"].isEmpty)
        assertEquals(
            listOf("Vila Natalina 2" to 1),
            rows[2]["usedIn"].toList().map { it["productName"].stringValue() to it["perKit"].intValue() },
        )
        assertEquals(listOf(5L), balance(get("$parts/$stocked"), "physical"))
        get(parts, 403, person("planning.open"))
        assertEquals(4, get(parts, actor = person("stock.open")).size())
    }

    /** "Usada em" lê só a última versão publicada de cada produto ativo: o produto desativado e o que virou produto intermediário saem. */
    @Test fun usedInKeepsOnlyTheLatestKitSheetOfActiveProducts() {
        val old = item(Kind.PRODUCT, "Vila Natalina 1")
        publish(village, 1)
        publish(old, 2)
        val usedIn = { get(parts).single()["usedIn"].toList().map { it["productName"].stringValue() } }
        assertEquals(listOf("Vila Natalina 1", "Vila Natalina 2"), usedIn())
        db.update("update item set active=false where id=?", old)
        assertEquals(listOf("Vila Natalina 2"), usedIn())
        publish(village, 1, StockOutput(item(Kind.MATERIAL, "Placa de MDF", item(Kind.CATEGORY, "Madeira"), unit), unit))
        assertEquals(emptyList<String>(), usedIn())
        assertTrue(get("$parts/$chalet")["usedIn"].isEmpty)
    }

    @Test fun aPartDetailSplitsProducedAdjustedAndAssembled() {
        val draft = sheets.create(
            GroupId(group),
            village,
            Sheet(listOf(PieceLine(chalet, 1, listOf(RouteStep("Corte"), RouteStep("Montagem")))), emptyList()),
        )
        sheets.publish(GroupId(group), village, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        val id = UUID.randomUUID()
        val order = "/api/units/$plant/production-orders/$id"
        put(order, mapOf("productId" to village, "version" to 1, "quantity" to 30))
        put("$order/release")
        for (step in 0..1) put("$order/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to 30, TOOK))
        move(chalet, "opening", 20)
        put("/api/units/$plant/planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 10))
        // O Kanban lê a OS com a separação dela.
        assertTrue(get("/api/units/$plant/production-orders/kanban").values().any { it["orderId"].stringValue() == "$id" })
        // As 30 do lote ficam com a OS aberta, e a separação dela tira 10 delas: só as do inventário estão livres.
        // A montagem lançada à mão conta como montada, e o estorno dela devolve; o inventário fica em "ajustes".
        move(chalet, "assembly", 4)
        val mistake = UUID.randomUUID()
        move(chalet, "assembly", 1, mistake)
        move(chalet, "reversal", 1, origin = mistake)
        val detail = get("$parts/$chalet")
        assertEquals("Chalé A Branca", detail["name"].stringValue())
        val usedIn = detail["usedIn"].toList().map { it["productName"].stringValue() to it["perKit"].intValue() }
        assertEquals(listOf("Vila Natalina 2" to 1), usedIn)
        val fields = arrayOf("produced", "adjusted", "assembled", "physical", "reserved", "free")
        val (produced, adjusted, assembled, physical) = balance(detail, *fields)
        assertEquals(listOf(30L, 20L, 4L, 46L, 30L, 16L), balance(detail, *fields))
        assertEquals(physical, produced + adjusted - assembled)
    }

    /**
     * A2-30 (dia na fábrica): o kit que a Embalagem terminou leva as peças, conferido ou não. A conferência corrigida para menos
     * devolve o kit a "por conferir": as peças não voltam ao livre nem à capacidade, a separação de outra OS não as toma, a da
     * própria OS não cabe no roteiro do produto (A2-31), e conferir de novo não deixa o saldo negativo.
     */
    @Test fun finishedKitsKeepTheirPartsWhenTheConferenceIsCorrectedDown() {
        val steps = listOf(RouteStep("Montagem"), RouteStep("Embalagem"))
        val pieces = listOf(PieceLine(chalet, 4, listOf(RouteStep("Corte"))))
        val draft = sheets.create(GroupId(group), village, Sheet(pieces, emptyList(), productSteps = steps))
        sheets.publishIn(db, plant, GroupId(group), village, draft, draft.revision, Actor("teste", "Engenharia"))
        val orders = "/api/units/$plant/production-orders"
        val (first, second) = List(2) { UUID.randomUUID() }
        for (id in listOf(first, second)) {
            put("$orders/$id", mapOf("productId" to village, "version" to 1, "quantity" to if (id == first) 5 else 1))
            put("$orders/$id/release")
        }
        for ((piece, step, quantity) in listOf(Triple(0, 0, 20), Triple(1, 0, 5), Triple(1, 1, 5))) {
            val report = mapOf("pieceIndex" to piece, "stepIndex" to step, "quantity" to quantity, TOOK)
            put("$orders/$first/reports/${UUID.randomUUID()}", report)
        }
        val capacity = "/api/units/$plant/planning/products/$village/versions/1/capacity"
        fun stock() = balance(get("$parts/$chalet"), "assembled", "physical", "free") + get(capacity)["kits"].longValue()
        val packed = listOf(20L, 0L, 0L, 0L)
        assertEquals(packed, stock())
        val receipt = UUID.randomUUID()
        put("$orders/$first/finished-receipts/$receipt", mapOf("quantity" to 5))
        assertEquals(packed, stock())
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 2, "reason" to "Recontagem")
        put("$orders/$first/corrections/${UUID.randomUUID()}", recount)
        assertEquals(packed, stock())
        val separations = "/api/units/$plant/planning/orders"
        put("$separations/$second/separations/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$orders/$second/closure", mapOf("reason" to "Sem peças"))
        put("$parts/$chalet/adjustments/${UUID.randomUUID()}", mapOf("current" to 0, "target" to 4), 204)
        put("$separations/$first/separations/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        val gained = listOf(20L, 4L, 4L, 1L)
        assertEquals(gained, stock())
        put("$orders/$first/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 3))
        assertEquals(gained, stock())
        // A tendência da quinzena conta a conferência pelo que vale agora: (2 corrigidos + 3) kits × 4 Chalés.
        val fortnight = get("/api/units/$plant/planning/fortnight")["parts"].single { it["id"].stringValue() == chalet.toString() }
        assertEquals("20", fortnight["total"].stringValue())
    }

    @Test fun historyIsPagedAndMarksReversals() {
        move(chalet, "opening", 12)
        val reserve = UUID.randomUUID()
        move(chalet, "reserve", 2, reserve)
        move(chalet, "reversal", 2, origin = reserve)
        val rows = get("$parts/$chalet")["history"]["items"].toList()
        assertEquals(listOf("reversal", "reserve", "opening"), rows.map { it["kind"].stringValue() })
        assertEquals(listOf(false, true, false), rows.map { it["reversed"].booleanValue() })
        assertTrue(get("$parts/${item(Kind.PART, "Casinha Branca")}")["history"]["items"].isEmpty)
        assertTrue(get("$parts/$chalet?after=2000-01-01T00:00~${UUID.randomUUID()}")["history"]["items"].isEmpty)
        assertEquals(3, get("$parts/$chalet?after=2999-01-01T00:00~${UUID.randomUUID()}")["history"]["items"].size())
        get("$parts/$chalet?after=x", 400)
        // Um segundo estorno da mesma origem conflita.
        move(chalet, "reversal", 2, origin = reserve, status = 409)
    }

    /** A2-28 (dia na fábrica): cada linha diz quando e quem lançou, e o estorno diz o que desfez; a pessoa só com `stock.data.people`. */
    @Test fun historySaysWhenWhoAndWhatAReversalUndid() {
        val loss = UUID.randomUUID()
        move(chalet, "opening", 5)
        move(chalet, "loss", 3, loss)
        val (undo, done) = put(
            "$parts/$chalet/movements/${UUID.randomUUID()}",
            mapOf("kind" to "reversal", "quantity" to 3, "reason" to "Lançado a mais", "origin" to loss),
            actor = person("stock.open", "stock.write", "stock.data.people"),
        )["history"]["items"].toList()
        assertEquals(listOf("loss", null), listOf(undo["originKind"]?.stringValue(), done["originKind"]?.stringValue()))
        assertEquals(listOf("Pessoa", "Direção de teste"), listOf(undo, done).map { it["actorName"].stringValue() })
        val at = java.time.Instant.parse(undo["createdAt"].stringValue())
        assertTrue(java.time.Duration.between(at, java.time.Instant.now()).abs() < java.time.Duration.ofMinutes(5), at.toString())
        val hidden = get("$parts/$chalet", actor = person("stock.open"))["history"]["items"].toList()
        assertEquals(listOf(false, false, false), hidden.map { it.has("actorName") })
        assertEquals(listOf(true, true, true), hidden.map { it.has("createdAt") })
    }

    @Test fun replayingAMoveAnswersTheSameAndPublishesOnce(events: ApplicationEvents) {
        val key = UUID.randomUUID()
        val first = move(chalet, "opening", 5, key)
        assertEquals(first, move(chalet, "opening", 5, key))
        assertEquals(listOf(chalet), events.stream(PartMoved::class.java).map { it.partId }.toList())
    }
}
