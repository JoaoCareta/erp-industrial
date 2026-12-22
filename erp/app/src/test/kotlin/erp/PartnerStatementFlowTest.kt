package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Resumo por terceiro, com uma OS de 100 kits (4 peças por kit) e estes lotes: peças completas com complemento (R$ 25,00, em
 * 30/11) e peças em aberto, do mesmo terceiro em duas grafias; kits encerrados com a perda hoje (R$ 8,00); peças de outro
 * terceiro sem retorno nenhum; e o contrato antigo, que paga conforme devolve.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PartnerStatementFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: SheetService,
) {
    private val account = UUID.randomUUID()
    private val group = "partner-group-$account"
    private val plant = "partner-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val root = "/api/units/$plant/outsourcing"
    private val admin = user(account)
    private val order = UUID.randomUUID()
    private val today = LocalDate.now(ZoneOffset.UTC)
    private val anyYear = "from=${today.minusMonths(6)}&until=${today.plusMonths(6)}"

    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }

    @BeforeEach fun factory() {
        db.createGroup(group)
        plant(plant)
        person(account, "Direção")
        db.update("insert into assignment(group_id,account_id,role_id) values(?,?,'admin')", group, account)
        val part = item(Kind.PART, "Chassi")
        val product = item(Kind.PRODUCT, "Vila")
        val route = listOf(RouteStep("Dobra"), RouteStep("Montagem"))
        val draft = sheets.create(GroupId(group), product, Sheet(listOf(PieceLine(part, 4, route)), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Direção"))
        put("/api/units/$plant/production-orders/$order", mapOf("productId" to product, "version" to 1, "quantity" to 100))
        put("/api/units/$plant/production-orders/$order/release")
    }

    private fun plant(id: String) = db.update("insert into plant(id,group_id,name) values(?,?,?)", id, group, id)

    private fun person(id: UUID, name: String) =
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), name)

    private fun item(kind: Kind, name: String) =
        catalog.save(GroupId(group), kind, ItemInput(UUID.randomUUID().toString(), name, "contagem"), null).id

    private fun put(path: String, body: Any? = null) {
        val response = mvc.put(path) {
            with(admin)
            if (body != null) {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
    }

    private fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun statement(query: String, actor: RequestPostProcessor = admin) = get("$root/statement?$query", actor = actor)

    private fun JsonNode.partner(name: String) = this["partners"].values().single { it["partner"].stringValue() == name }["totals"]

    /** Lotes, enviadas, devolvidas, perdas e em aberto hoje. */
    private fun JsonNode.moved() = listOf("lots", "sent", "returned", "lost", "open").map { this[it].longValue() }

    private fun dispatch(partner: String, date: String, quantity: Int, price: String, unit: String = "piece"): String {
        val service = if (unit == "kit") emptyMap() else mapOf("pieceIndex" to 0, "stepIndex" to 0)
        val lot = "$root/${UUID.randomUUID()}"
        val sent = mapOf("partner" to partner, "date" to date, "quantity" to quantity, "unitPrice" to price)
        put(lot, mapOf("orderId" to order, "contractUnit" to unit) + service + sent)
        return lot
    }

    private fun returned(lot: String, date: String, returned: Int, lost: Int) = put(
        "$lot/returns/${UUID.randomUUID()}",
        mapOf("date" to date, "returned" to returned, "lost" to lost, "note" to "Retorno"),
    )

    /** Lote do contrato antigo, que paga conforme devolve e nunca é liberado. */
    private fun legacy(partner: String, shipped: String, quantity: Int): String {
        val id = UUID.randomUUID()
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion) values(?,?,?,0,?,?,?,2,?,?,'piece',false)""",
            plant, id, order, partner, shipped, quantity, account.toString(), issuer,
        )
        return "$root/$id"
    }

    private fun lots() {
        returned(legacy("Oficina Anterior", "2026-11-10", 10), "2026-11-12", 8, 0)
        val complete = dispatch("DOBRA FACIL", "2026-11-20", 50, "0.50")
        returned(complete, "2026-11-25", 46, 4)
        put("$complete/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "quantity" to 4, "note" to "Reposição"))
        returned(complete, "2026-11-30", 4, 0)
        returned(dispatch("Dobra Fácil", "2026-12-01", 10, "0.50"), "2026-12-03", 3, 0)
        val kits = dispatch("Dobra Fácil", "2026-12-02", 5, "2.00", unit = "kit")
        returned(kits, "2026-12-05", 4, 1)
        put("$kits/closure/${UUID.randomUUID()}")
        dispatch("Solda Norte", "2026-12-04", 20, "1.00")
    }

    @Test fun theReleasePeriodSumsWhatIsDueToEachPartnerLikeManagement() {
        lots()
        val november = "from=2026-11-01&until=2026-11-30"
        val released = statement("by=release&$november")
        assertEquals(
            listOf("Dobra Fácil", "Oficina Anterior", "Solda Norte"),
            released["partners"].values().map {
                it["partner"].stringValue()
            },
        )
        val bent = released.partner("Dobra Fácil")
        // 50 enviadas mais 4 do complemento; as 7 em aberto são do lote de dezembro, fora do período.
        assertEquals(listOf(1L, 54L, 50L, 4L, 7L), bent["pieces"].moved())
        assertTrue(bent["kits"].isNull)
        assertEquals(listOf(1L, 1L), listOf("lots", "openLots").map { bent[it].longValue() })
        assertEquals("25.00", bent["payable"].stringValue())
        // Quem só tem serviço em aberto também aparece, com zero lotes; o contrato antigo nunca entra pela liberação.
        assertEquals(listOf(0L, 0L, 0L, 0L, 20L), released.partner("Solda Norte")["pieces"].moved())
        assertEquals(listOf(0L, 0L, 0L, 0L, 2L), released.partner("Oficina Anterior")["pieces"].moved())
        assertEquals("0.00", released.partner("Oficina Anterior")["payable"].stringValue())
        assertEquals(listOf(1L, 54L, 50L, 4L, 29L), released["total"]["pieces"].moved())

        val management = "/api/units/$plant/dashboard/management/outsourcing"
        assertEquals("25.00", released["total"]["payable"].stringValue())
        assertEquals("25.00", get("$management?$november")["total"].stringValue())
        // Sem datas, o histórico inteiro: entra o lote de kits encerrado hoje com a perda.
        assertEquals("33.00", statement("by=release")["total"]["payable"].stringValue())
        assertEquals("33.00", get("$management?$anyYear")["total"].stringValue())
    }

    @Test fun theDispatchPeriodShowsWhatWentOutAndSumsOnlyReleasedLots() {
        lots()
        val december = statement("by=dispatch&from=2026-12-01")
        assertEquals(
            listOf("Dobra Fácil", "Oficina Anterior", "Solda Norte"),
            december["partners"].values().map {
                it["partner"].stringValue()
            },
        )
        val bent = december.partner("Dobra Fácil")
        assertEquals(listOf(1L, 10L, 3L, 0L, 7L), bent["pieces"].moved())
        assertEquals(listOf(1L, 5L, 4L, 1L, 0L), bent["kits"].moved())
        assertEquals("8.00", bent["payable"].stringValue())
        assertEquals("0.00", december.partner("Solda Norte")["payable"].stringValue())
        val old = statement("by=dispatch&until=2026-11-10").partner("Oficina Anterior")
        assertEquals(listOf(1L, 10L, 8L, 0L, 2L), old["pieces"].moved())
        assertEquals("0.00", old["payable"].stringValue())
    }

    @Test fun theLotsOfAPartnerComeUnderEverySpellingAndPeriod() {
        lots()
        assertEquals(listOf("Dobra Fácil", "Oficina Anterior", "Solda Norte"), get("$root/partners").values().map { it.stringValue() })
        fun quantities(query: String) = get("$root?$query")["items"].values().map { it["quantity"].intValue() }
        assertEquals(listOf(5, 10, 50), quantities("partner=dobra facil"))
        assertEquals(listOf(50), quantities("partner=Dobra Fácil&by=release&from=2026-11-01&until=2026-11-30"))
        assertEquals(listOf(5, 50), quantities("partner=Dobra Fácil&by=release"))
        assertEquals(listOf(10, 50), quantities("partner=Dobra Fácil&by=dispatch&until=2026-12-01"))
        assertEquals(listOf(20, 5, 10, 50, 10), quantities("after=2999-01-01~1"))
        assertTrue(quantities("partner=Oficina Nova").isEmpty())
        // Auditoria de UI: cada lote diz a situação, e o filtro aceita uma ou várias, junto dos outros e do cursor.
        val states = get(root)["items"].values().map { it["state"].stringValue() }
        assertEquals(listOf("open", "closed", "partial", "closed", "partial"), states)
        assertEquals(listOf(20, 5, 10, 50, 10), quantities("state="))
        assertEquals(listOf(20), quantities("state=open"))
        assertEquals(listOf(5, 50), quantities("state=closed"))
        assertEquals(listOf(20, 10, 10), quantities("state=open,partial"))
        assertEquals(listOf(10), quantities("state=open,partial&partner=dobra facil&by=dispatch&from=2026-12-01"))
        assertEquals(listOf(10), quantities("state=partial&after=2026-12-01~1"))
        assertEquals("Situação do lote inválida.", get("$root?state=open,aberto", 400)["error"].stringValue())
        for (path in listOf("$root/statement?", "$root?")) {
            val inverted = get("${path}from=2026-12-02&until=2026-12-01", 400)["error"].stringValue()
            assertEquals("A data inicial não pode ser posterior à data final.", inverted)
            get("${path}by=payment", 400)
        }
        // Fora da faixa de datas do banco (o campo de data manda o ano 0002 enquanto a pessoa digita 2026), nada se perde.
        for (from in listOf("0002-12-01", "-5000-01-01")) {
            assertEquals(listOf(20, 5, 10, 50, 10), quantities("from=$from"))
            assertEquals(3, get("$root/statement?by=dispatch&from=$from")["partners"].size())
        }
    }

    @Test fun theTotalCoversMoreLotsThanOnePage() {
        repeat(101) { legacy("Oficina Anterior", "2026-11-10", 1) }
        returned(legacy("Oficina Anterior", "2026-11-11", 1), "2026-11-12", 1, 0)
        assertEquals(listOf(102L, 102L, 1L, 0L, 101L), statement("by=dispatch").partner("Oficina Anterior")["pieces"].moved())
        val first = get("$root?partner=Oficina Anterior&state=open")
        assertEquals(100, first["items"].size())
        val next = get("$root?partner=Oficina Anterior&state=open&after=${first["next"].stringValue()}")
        assertEquals(1, next["items"].size())
        assertTrue(next["next"].isNull)
    }

    @Test fun amountsNeedCostsAndPricesAndAnotherUnitSeesNothing() {
        lots()
        val clerk = UUID.randomUUID()
        person(clerk, "Consulta de terceiros")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, clerk)
        fun allow(key: String) =
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, clerk, key)
        for (path in listOf("statement", "partners")) get("$root/$path", 403, user(clerk))
        allow("outsourcing.open")
        fun payable() = statement("by=release", user(clerk)).let {
            (it["partners"].values().map { row -> row["totals"] } + listOf(it["total"])).map { t -> t["payable"] }
        }
        assertTrue(payable().all { it.isNull })
        assertEquals(listOf(1L, 5L, 4L, 1L, 0L), statement("by=release", user(clerk))["total"]["kits"].moved())
        assertEquals(3, get("$root/partners", actor = user(clerk)).size())
        allow("outsourcing.data.prices")
        assertTrue(payable().all { it.isNull })
        allow("outsourcing.data.costs")
        assertTrue(payable().none { it.isNull })

        val other = "other-$plant"
        plant(other)
        val empty = get("/api/units/$other/outsourcing/statement")
        assertTrue(empty["partners"].isEmpty)
        assertTrue(empty["total"]["pieces"].isNull)
        assertTrue(get("/api/units/$other/outsourcing/partners").isEmpty)
        get("/api/units/$other/outsourcing/statement", 403, user(clerk))
    }
}
