package erp

import erp.costs.application.BasePriceChanged
import erp.costs.application.ChannelChanged
import erp.costs.application.ListingChanged
import erp.costs.application.SalesChannelService
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelRates
import erp.costs.domain.RatesChange
import erp.costs.domain.Replacement
import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.kernel.Actor
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class SalesChannelSettingsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val channels: SalesChannelService,
    private val catalog: CatalogService,
    private val json: ObjectMapper,
    private val db: JdbcTemplate,
) {
    private val plant = "eduk"

    private fun token(suffix: Int) =
        jwt().jwt { it.subject("00000000-0000-4000-8000-%012d".format(suffix)).issuer(System.getenv("OIDC_ISSUER")) }

    private val admin = token(2)

    private fun read(response: org.springframework.mock.web.MockHttpServletResponse, status: Int): JsonNode {
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun patch(path: String, body: String, status: Int, actor: RequestPostProcessor) = read(
        mvc.patch("/api/units/$path") {
            with(actor)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn().response,
        status,
    )

    private fun get(path: String, status: Int = 200, actor: RequestPostProcessor = admin) =
        read(mvc.get("/api/units/$path") { with(actor) }.andReturn().response, status)

    private fun update(id: String, body: String, status: Int = 200, unit: String = plant, actor: RequestPostProcessor = admin) =
        patch("$unit/costs/channels/$id", body, status, actor)

    private fun listing(product: UUID, channel: String, body: String, status: Int = 200) =
        patch("$plant/costs/products/$product/channels/$channel", body, status, admin)

    private fun list(product: UUID?, unit: String = plant, status: Int = 200, actor: RequestPostProcessor = admin) =
        get("$unit/costs/channels" + (product?.let { "?productId=$it" } ?: ""), status, actor).toList()

    private fun sales(unit: String = plant, actor: RequestPostProcessor = admin) =
        get("$unit/sales/channels", actor = actor).toList().map { it["id"].stringValue() }

    private fun JsonNode.rates() = get("rates").run { ChannelRates(rate("commission"), cents("fixed"), rate("payment"), rate("tax")) }

    private fun JsonNode.rate(key: String) = cents(key)?.let(::BasisPoints)

    private fun JsonNode.cents(key: String) = get(key)?.takeUnless { it.isNull }?.longValue()

    private fun product(group: String = "mundo-eduk") =
        catalog.save(GroupId(group), Kind.PRODUCT, ItemInput(UUID.randomUUID().toString(), "Relógio"), null).id

    @Test fun storesDefaultsAndPartialRatesInThePlantAndListingValuesPerProduct(events: ApplicationEvents) {
        val p = product()
        val otherProduct = product()
        val initial = list(p)
        assertEquals(listOf("shopee", "ml", "tiktok", "shein", "site", "whatsapp"), initial.map { it["id"].stringValue() })
        assertTrue(
            initial.all {
                !it["active"].booleanValue() && it.rates() == ChannelRates() && it.cents("ref") == null && it.cents("fixedOverride") == null
            },
        )
        assertThrows<DomainError.Invalid> { channels.activeName(PlantId(plant), "site") }
        val custom = UUID.randomUUID().toString()
        val created = update(custom, """{"name":"  Balcão  ","active":true}""")
        assertEquals("Balcão", created["name"].stringValue())
        assertEquals(created, update(custom, """{"name":"Balcão","active":true}"""))
        val expected = ChannelRates(BasisPoints(1500), 400L, BasisPoints(0), null)
        update("ml", """{"active":true,"rates":{"commission":1500,"fixed":400,"payment":0}}""")
        assertEquals(expected, list(null).first { it["id"].stringValue() == "ml" }.rates())
        assertEquals(5300L, listing(p, "ml", """{"ref":5300}""").cents("ref"))
        val saved = listing(p, "ml", """{"fixedOverride":0}""")
        assertEquals(5300L, saved.cents("ref"))
        assertEquals(0L, saved.cents("fixedOverride"))
        update("ml", """{"rates":{"tax":900,"fixed":null}}""")
        val current = list(p).first { it["id"].stringValue() == "ml" }
        assertEquals(expected.copy(tax = BasisPoints(900), fixed = null), current.rates())
        assertEquals(0L, current.cents("fixedOverride"))
        assertEquals(5300L, current.cents("ref"))
        assertNull(list(otherProduct).first { it["id"].stringValue() == "ml" }.cents("ref"))
        val direct = listing(p, "whatsapp", """{"fixedOverride":100}""")
        assertNull(direct.cents("ref"))
        assertEquals(100L, direct.cents("fixedOverride"))
        assertNull(listing(p, "ml", """{"ref":null,"fixedOverride":null}""").cents("ref"))
        assertEquals("Mercado Livre", channels.activeName(PlantId(plant), "ml"))
        assertEquals(setOf(custom, "ml"), sales().toSet())
        update("ml", """{"active":false}""")
        assertEquals(listOf(custom), sales())
        assertThrows<DomainError.Invalid> { channels.activeName(PlantId(plant), "ml") }
        assertThrows<DomainError.NotFound> { channels.activeName(PlantId(plant), "missing") }
        // Como a condição do produto, o canal só grava, audita e publica quando muda (FC2): repetir o Balcão não conta.
        assertEquals(listOf(custom, "ml", "ml", "ml"), events.stream(ChannelChanged::class.java).map { it.channelId }.toList())
        assertEquals(listOf("ml", "ml", "whatsapp", "ml"), events.stream(ListingChanged::class.java).map { it.channelId }.toList())
        val audited = "select count(*) from access_audit where action='costs.channel.change' and target=?"
        assertEquals(1, db.queryForObject(audited, Int::class.java, "$plant/$custom"))
    }

    @Test fun theOutcomeOfASaleUsesTheStoredRatesOfTheProductInTheChannel() {
        val p = product()
        update("shopee", """{"active":true,"rates":{"commission":2000,"fixed":400,"payment":500,"tax":1100}}""")
        fun outcome(query: String, status: Int = 200, product: UUID = p, channel: String = "shopee") =
            get("$plant/costs/products/$product/channels/$channel/outcome?$query", status)
        assertEquals(
            json.readTree("""{"fees":{"commission":400,"fixed":400,"payment":100,"tax":220},"total":1120,"net":380,"margin":1900}"""),
            outcome("price=2000&direct=500"),
        )
        listing(p, "shopee", """{"fixedOverride":250}""")
        val withoutCost = outcome("price=2000")
        assertEquals(250L, withoutCost["fees"]["fixed"].longValue())
        assertEquals(970L, withoutCost["total"].longValue())
        assertTrue(withoutCost["net"].isNull && withoutCost["margin"].isNull)
        outcome("price=-1", 400)
        outcome("direct=500", 400)
        outcome("price=2000", 404, channel = UUID.randomUUID().toString())
        outcome("price=2000", 404, product = UUID.randomUUID())
    }

    @Test fun validatesAllChangesBeforeWritingAndRejectsDuplicateNames() {
        val p = product()
        for (body in listOf(
            "[]", "{}", """{"bogus":1}""", """{"name":"  "}""", """{"active":null}""", """{"name":25}""",
            """{"rates":null}""", """{"rates":{}}""", """{"rates":{"unknown":1}}""", """{"rates":{"commission":10001}}""",
            """{"rates":{"tax":0.1}}""", """{"rates":{"payment":-1}}""", """{"rates":{"fixed":"400"}}""",
            """{"rates":{"fixed":90000000000000000000}}""", """{"active":true,"rates":{"tax":10001}}""",
        )) {
            update("shopee", body, 400)
        }
        assertFalse(list(null).first()["active"].booleanValue())
        val id = UUID.randomUUID().toString()
        update("not-a-uuid", """{"name":"A"}""", 400)
        update(id, """{"active":true}""", 400)
        for (name in listOf("a".repeat(71), "́")) update(id, json.writeValueAsString(mapOf("name" to name)), 400)
        update(id, """{"name":"SHÓPEE"}""", 409)
        assertEquals("Varejo", update(id, """{"name":"Varejo"}""")["name"].stringValue())
        assertEquals("Loja", update(id, """{"name":"Loja"}""")["name"].stringValue())
        update("site", """{"name":"Loja"}""", 409)
        for (body in listOf("{}", """{"rates":{}}""", """{"ref":0}""", """{"fixedOverride":-1}""", """{"ref":"5300"}""")) {
            listing(p, "shopee", body, 400)
        }
        listing(p, "missing", """{"ref":100}""", 404)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun concurrentPartialChangesToANewPlantsChannelPreserveBothValues() {
        val isolated = "channel-test-" + UUID.randomUUID()
        db.update("insert into plant(id,group_id,name) values (?,'mundo-eduk',?)", isolated, isolated)
        try {
            val start = CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { pool ->
                val writes = listOf(
                    ChannelChange(rates = RatesChange(commission = Replacement(BasisPoints(1234)))),
                    ChannelChange(active = true),
                ).map { change ->
                    pool.submit {
                        start.await()
                        channels.change(PlantId(isolated), "site", change, Actor("https://fixture.example/realms/test", "fixture"))
                    }
                }
                start.countDown()
                writes.forEach { it.get(20, TimeUnit.SECONDS) }
            }
            val site = channels.list(PlantId(isolated)).first { it.id == "site" }
            assertTrue(site.active)
            assertEquals(BasisPoints(1234), site.rates.commission)
            assertFalse(channels.list(PlantId(plant)).first { it.id == "site" }.active)
        } finally {
            db.update("delete from sales_channel where plant_id=?", isolated)
            db.update("delete from plant where id=?", isolated)
        }
    }

    @Test fun validatesTheProductAgainstThePlantsGroupAndSeparatesSalesReadingAndPriceAdministration() {
        val unknown = product("grupo-demo")
        list(unknown, status = 404)
        listing(unknown, "ml", """{"ref":500}""", 404)
        val manager = token(7)
        assertTrue(sales("birigui", manager).isEmpty())
        list(null, "birigui", 403, manager)
        db.update(
            """insert into operational_grant(group_id,plant_id,account_id,action,enabled)
            values ('grupo-demo','birigui','00000000-0000-4000-8000-000000000007','costs.read',true)""",
        )
        assertEquals(6, list(null, "birigui", actor = manager).size)
        update("ml", """{"active":true}""", 403, "birigui", manager)
        list(null, plant, 403, manager)
    }

    private fun basePrice(product: UUID, body: String, status: Int = 200) = read(
        mvc.put("/api/units/$plant/costs/products/$product/base-price") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn().response,
        status,
    )

    private fun saleTerms(product: UUID) =
        get("$plant/sales/channel-terms").toList().single { it["productId"].stringValue() == product.toString() }["channels"].toList()

    @Test fun basePriceFillsChannelsWithoutTheirOwnReferenceAndReachesSales(events: ApplicationEvents) {
        val p = product()
        assertTrue(get("$plant/costs/products/$p/base-price")["price"].isNull)
        update("ml", """{"active":true,"rates":{"commission":1500,"fixed":400}}""")
        update("site", """{"active":true}""")
        listing(p, "ml", """{"ref":5300,"fixedOverride":250}""")
        assertTrue(saleTerms(p).single { it["id"].stringValue() == "site" }["price"].isNull)
        assertEquals(3590L, basePrice(p, """{"price":3590}""")["price"].longValue())
        assertEquals(3590L, basePrice(p, """{"price":3590}""")["price"].longValue())
        assertEquals(3590L, get("$plant/costs/products/$p/base-price")["price"].longValue())
        val terms = saleTerms(p).associateBy { it["id"].stringValue() }
        assertEquals(setOf("ml", "site"), terms.keys)
        assertEquals("53.00", terms.getValue("ml")["price"].stringValue())
        assertEquals(1500L, terms.getValue("ml")["rates"]["commission"].longValue())
        assertEquals(250L, terms.getValue("ml")["rates"]["fixed"].longValue())
        assertEquals("35.90", terms.getValue("site")["price"].stringValue())
        assertEquals("35.90", channels.referencePrice(PlantId(plant), p, "site")?.toString())
        assertEquals("53.00", channels.referencePrice(PlantId(plant), p, "ml")?.toString())
        for (body in listOf("{}", """{"price":0}""", """{"price":"10"}""", """{"price":1.5}""", """{"other":1}""")) {
            basePrice(p, body, 400)
        }
        basePrice(UUID.randomUUID(), """{"price":100}""", 404)
        assertTrue(basePrice(p, """{"price":null}""")["price"].isNull)
        assertTrue(saleTerms(p).single { it["id"].stringValue() == "site" }["price"].isNull)
        assertNull(channels.referencePrice(PlantId(plant), p, "site"))
        // Gravar e apagar publicam o fato; repetir o mesmo preço ou recusar não publica (C9).
        val changed = BasePriceChanged(PlantId(plant), p)
        assertEquals(listOf(changed, changed), events.stream(BasePriceChanged::class.java).toList())
        // Revalidação da V12: o histórico grava canal, produto e valores em campos, com o nome; a tela põe R$ e %. O preço no
        // canal e o preço base gravam o valor anterior e o novo (Terceiro dia, T1-15).
        assertEquals(
            "channel=Mercado Livre;active=true;commission=1500;fixed=400",
            db.queryForObject(
                "select reason from access_audit where action='costs.channel.change' and target=? order by id desc limit 1",
                String::class.java,
                "$plant/ml",
            ),
        )
        assertEquals(
            listOf(
                "product=Relógio;channel=Mercado Livre;ref= → 5300;fixedOverride= → 250",
                "product=Relógio;price= → 3590",
                "product=Relógio;price=3590 → ",
            ),
            db.queryForList(
                "select reason from access_audit where action in ('costs.listing.change','costs.base-price.change') and target like ? order by id",
                String::class.java,
                "$plant/$p%",
            ),
        )
    }

    @Test fun salesTermsBasePriceAndStageRatesHideWhatThePersonCannotSee() {
        val p = product()
        update("ml", """{"active":true,"rates":{"commission":1500}}""")
        listing(p, "ml", """{"ref":5300}""")
        assertEquals(3590L, basePrice(p, """{"price":3590}""")["price"].longValue())
        // Repetir o mesmo preço não grava de novo.
        assertEquals(3590L, basePrice(p, """{"price":3590}""")["price"].longValue())
        val id = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values (?,'mundo-eduk',?,?,'Vendedora')",
            id,
            System.getenv("OIDC_ISSUER"),
            id.toString(),
        )
        db.update("insert into user_policy(plant_id,account_id) values ('eduk',?)", id)
        fun allow(key: String) =
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values ('eduk',?,?,'allow')", id, key)
        listOf("sales.open", "costs.open", "costs.simulate").forEach(::allow)
        val seller = jwt().jwt { it.subject(id.toString()).issuer(System.getenv("OIDC_ISSUER")) }
        fun terms() = get("$plant/sales/channel-terms", actor = seller).toList()
            .single { it["productId"].stringValue() == p.toString() }["channels"].single { it["id"].stringValue() == "ml" }
        assertTrue(terms()["price"].isNull)
        assertTrue(terms()["rates"].isNull)
        allow("sales.data.prices")
        assertEquals("53.00", terms()["price"].stringValue())
        assertTrue(terms()["rates"].isNull)
        allow("sales.data.margin")
        assertEquals(1500L, terms()["rates"]["commission"].longValue())
        assertTrue(get("$plant/costs/products/$p/base-price", actor = seller)["price"].isNull)
        assertTrue(get("$plant/costs/stage-rates", actor = seller).isEmpty)
        mvc.put("/api/units/$plant/costs/stage-rates") {
            with(seller)
            contentType = MediaType.APPLICATION_JSON
            content = """{"Corte":"10"}"""
        }.andExpect { status { isForbidden() } }
    }

    /** Volta ao 10/10, 3.13: os termos de todos os produtos saem de uma leitura, e cada um segue com o próprio anúncio e preço base. */
    @Test fun channelTermsReadEveryProductAtOnce() {
        val listed = product()
        val based = product()
        update("ml", """{"active":true,"rates":{"commission":1500,"fixed":400}}""")
        listing(listed, "ml", """{"ref":5300,"fixedOverride":250}""")
        basePrice(based, """{"price":3590}""")
        val terms = get("$plant/sales/channel-terms").toList().associate {
            it["productId"].stringValue() to it["channels"].single { channel -> channel["id"].stringValue() == "ml" }
        }
        assertEquals("53.00", terms.getValue(listed.toString())["price"].stringValue())
        assertEquals(250L, terms.getValue(listed.toString())["rates"]["fixed"].longValue())
        assertEquals("35.90", terms.getValue(based.toString())["price"].stringValue())
        assertEquals(400L, terms.getValue(based.toString())["rates"]["fixed"].longValue())
        assertEquals(1500L, terms.getValue(based.toString())["rates"]["commission"].longValue())
    }
}
