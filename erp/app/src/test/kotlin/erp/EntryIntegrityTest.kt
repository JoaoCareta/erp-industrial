package erp

import erp.access.domain.DEFAULT_TIME_ZONE
import erp.sales.application.KitStockOpened
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Auditoria 1.2: os valores absurdos que a auditoria conseguiu gravar pela API voltam com 400 ou 409 e mensagem clara.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class EntryIntegrityTest @Autowired constructor(val mvc: MockMvc, val db: JdbcTemplate, val json: ObjectMapper) {
    private val group = UUID.randomUUID().toString()
    private val plant = "integridade-$group"
    private val base = "/api/units/$plant"
    private val issuer = System.getenv("OIDC_ISSUER")
    private val product = UUID.randomUUID()

    // A API data pelo fuso da fábrica; o relógio do CI está em UTC e passa da meia-noite antes de São Paulo.
    private val today = LocalDate.now(ZoneId.of(DEFAULT_TIME_ZONE))

    private fun account(role: String): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), role)
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,?,?)", group, id, role, plant)
        return jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    }

    private val admin by lazy {
        db.createGroup(group)
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, plant)
        db.update("insert into item(id,group_id,kind,code,name,dimension,active) values(?,?,'product','P','Kit','',true)", product, group)
        account("admin")
    }

    private fun send(method: String, path: String, body: Any?, status: Int, actor: RequestPostProcessor = admin): JsonNode {
        val content = body as? String ?: json.writeValueAsString(body)
        val response = when (method) {
            "patch" -> mvc.patch(base + path) {
                with(actor)
                contentType = MediaType.APPLICATION_JSON
                this.content = content
            }
            else -> mvc.put(base + path) {
                with(actor)
                contentType = MediaType.APPLICATION_JSON
                this.content = content
            }
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun put(path: String, body: Any?, status: Int = 200, actor: RequestPostProcessor = admin) =
        send("put", path, body, status, actor)

    /** Toda venda sai de um canal cadastrado e habilitado (C8). */
    private val channel by lazy {
        send("patch", "/costs/channels/whatsapp", mapOf("active" to true), 200)
        "whatsapp"
    }

    private fun sale(date: Any = today.toString(), price: String = "10", quantity: Int = 1) = mapOf(
        "productId" to product,
        "date" to date,
        "channel" to "Loja",
        "channelId" to channel,
        "quantity" to quantity,
        "unitPrice" to price,
    )

    @Test fun aSaleComesOnlyFromARegisteredAndEnabledChannel() {
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        val error = put("/sales/${UUID.randomUUID()}", sale() - "channelId", 400)
        assertEquals("Escolha um canal de venda cadastrado.", error["error"].stringValue())
        fun refused(channelId: String, status: Int) = put("/sales/${UUID.randomUUID()}", sale() + ("channelId" to channelId), status)
        assertEquals("Canal não encontrado.", refused("inventado", 404)["error"].stringValue())
        assertEquals("Canal de venda desabilitado.", refused("shopee", 400)["error"].stringValue())
        refused(" ", 400)
        assertEquals("WhatsApp", put("/sales/${UUID.randomUUID()}", sale())["channel"].stringValue())
    }

    @Test fun absurdValuesAreRefusedWithAClearMessage() {
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 2_000_000_000), 400)
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        for (date in listOf("1900-01-01", "9999-12-31", today.plusDays(1).toString())) {
            val error = put("/sales/${UUID.randomUUID()}", sale(date), 400)
            assertEquals("Informe uma data entre 01/01/2000 e hoje.", error["error"].stringValue())
        }
        put("/sales/${UUID.randomUUID()}", sale(price = "9999999999999.99"), 400)
        put("/sales/${UUID.randomUUID()}", sale(quantity = 1_000_001), 400)
        val sold = UUID.randomUUID()
        put("/sales/$sold", sale())
        put("/sales/$sold/dispatches/${UUID.randomUUID()}", mapOf("date" to "9999-12-31", "quantity" to 1), 400)
        put("/sales/$sold/cancellation", mapOf("date" to "1900-01-01"), 400)
        val purchase = mapOf(
            "materialId" to UUID.randomUUID(),
            "unitId" to UUID.randomUUID(),
            "quantity" to "1",
            "amount" to "10",
            "date" to "9999-12-31",
            "supplier" to "Madeireira",
        )
        assertEquals(
            "Informe uma data entre 01/01/2000 e hoje.",
            put("/purchases/${UUID.randomUUID()}", purchase, 400)["error"].stringValue(),
        )
        val period = mvc.get("$base/dashboard/management/sales?from=0001-01-01&until=9999-12-31") { with(admin) }.andReturn().response
        assertEquals(400, period.status, period.contentAsString)
    }

    @Test fun malformedRequestsGetAFixedMessage() {
        for (body in listOf("{", "[".repeat(100) + "]".repeat(100), """{"quantity": 1${"0".repeat(50)}}""")) {
            val error = put("/sales/products/$product/opening/${UUID.randomUUID()}", body, 400)
            assertEquals("Dados inválidos.", error["error"].stringValue(), body)
        }
        assertEquals(
            "Dados inválidos.",
            put("/sales/products/nao-e-uuid/opening/${UUID.randomUUID()}", mapOf("quantity" to 1), 400)["error"].stringValue(),
        )
    }

    /** Os filtros que a rota recebe num objeto recusam o valor malformado como os recebidos um a um, e o vazio não filtra. */
    @Test fun malformedFiltersGetTheSameFixedMessage() {
        fun read(route: String) = mvc.get("$base/$route") { with(admin) }.andReturn().response
        val malformed =
            listOf("purchases?from=ontem", "purchases?materialId=x", "outsourcing?from=ontem", "outsourcing/statement?until=ontem")
        for (route in malformed) {
            val refused = read(route)
            assertEquals(400 to """{"error":"Dados inválidos."}""", refused.status to refused.getContentAsString(Charsets.UTF_8), route)
        }
        for (route in listOf("purchases?from=&materialId=", "outsourcing?by=&from=", "outsourcing/statement?by=&until=")) {
            assertEquals(200, read(route).status, route)
        }
    }

    /** O inventário inicial entra uma vez; corrigir o saldo depois é do ajuste do estoque (ADR 0055), e não de Vendas. */
    @Test fun theOpeningIsRegisteredOnceAndPublishesItsFact(events: ApplicationEvents) {
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        assertEquals(listOf(10), events.stream(KitStockOpened::class.java).map { it.kits }.toList())
    }

    /** Terceiro dia, Q1-06: o inventário inicial registrado com 0 já conta como registrado, e a lista de produtos diz isso. */
    @Test fun anOpeningOfZeroCountsAsRegisteredAndTheProductListSaysSo() {
        fun opened() = json.readTree(mvc.get("$base/sales/products") { with(admin) }.andReturn().response.contentAsString)
            .first { it["productId"].stringValue() == product.toString() }["balance"]["opened"].booleanValue()
        assertFalse(opened())
        val first = put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 0))
        assertEquals(0, first["opening"].intValue())
        assertTrue(first["opened"].booleanValue())
        assertTrue(opened())
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 3), 409)
    }

    /** Auditoria 2.7/2.8: código com teto e único sem diferenciar caixa, acento ou caractere invisível. */
    @Test fun catalogCodesHaveCeilingsAndIgnoreCaseAndAccents() {
        fun create(code: String, name: String = "Peça") = mvc.post("$base/catalog/part") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("code" to code, "name" to name))
        }.andReturn().response
        assertEquals(200, create("CAT").status)
        for (duplicate in listOf("cat", "Cát", "C${'\u200B'}AT", " CAT ")) {
            val response = create(duplicate)
            assertEquals(409, response.status, duplicate)
            assertEquals("Código já cadastrado.", json.readTree(response.contentAsString)["error"].stringValue())
        }
        assertEquals(400, create("C".repeat(41)).status)
        assertEquals(400, create("NOVO", "N".repeat(161)).status)
        val stored = db.queryForObject("select code from item where group_id=? and kind='part'", String::class.java, group)
        assertEquals("CAT", stored)
    }

    @Test fun theReferencePriceComesFromTheChannelNotFromTheScreen() {
        send("patch", "/costs/channels/site", mapOf("active" to true), 200)
        send("patch", "/costs/products/$product/channels/site", mapOf("ref" to 2000), 200)
        send("patch", "/costs/channels/site", mapOf("rates" to mapOf("commission" to 6_000, "payment" to 3_000, "tax" to 1_001)), 400)
        put("/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        val body = sale() + mapOf("channel" to "Site", "channelId" to "site", "referencePrice" to "1.00")
        assertEquals("20.00", put("/sales/${UUID.randomUUID()}", body)["referencePrice"].stringValue())
    }
}
