package erp

import erp.access.api.PlantDirectory
import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.harness.Command
import erp.harness.Races
import erp.harness.race
import erp.purchasing.application.MaterialPriceChanged
import erp.purchasing.domain.PurchaseOrder
import erp.shared.adapters.persistence.one
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID

/** O preço por unidade da matéria-prima em Compras: a rota, o preço em uso e o custo do inventário inicial. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class MaterialPriceTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val calendar: PlantDirectory,
) {
    private val account = UUID.randomUUID()
    private val group = "price-group-$account"
    private val plant = "price-plant-$account"
    private val issuer: String = System.getenv("OIDC_ISSUER")
    private val admin = jwt().jwt { it.subject(account.toString()).issuer(issuer) }
    private val units = "/api/units/$plant"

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
    private val unit by lazy { item(Kind.UNIT, "Placa") }
    private fun material() = item(Kind.MATERIAL, "Placa de MDF", item(Kind.CATEGORY, "Madeira"), unit)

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

    private fun purchase(material: UUID, date: String, amount: String = "100") = put(
        "$units/purchases/${UUID.randomUUID()}",
        mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to amount,
            "date" to date,
            "supplier" to "Madeireira",
        ),
    )

    private fun get(path: String, actor: RequestPostProcessor = admin, status: Int = 200): JsonNode {
        val response = mvc.get(path) { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun user(id: UUID) = jwt().jwt { it.subject(id.toString()).issuer(issuer) }

    /** Conta gerenciada da fábrica com as [keys] liberadas na unidade inteira. */
    private fun person(vararg keys: String): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Pessoa")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, id)
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, id, key)
        }
        return user(id)
    }

    private val prices = "$units/purchases/prices"
    private fun price(material: UUID, text: Any, status: Int = 200, actor: RequestPostProcessor = admin, unitId: UUID = unit) =
        put("$prices/$material", mapOf("unitId" to unitId, "unitPrice" to text), status, actor)

    /** Salva o cadastro de [material] na unidade [unitId], como a tela da Engenharia. */
    private fun edit(material: UUID, unitId: UUID, status: Int = 200, name: String = "Placa de MDF"): JsonNode {
        val saved = catalog.get(GroupId(group), material, Kind.MATERIAL)
        val references = mapOf("categoryId" to saved.value.categoryId, "unitId" to unitId)
        val body = references + mapOf("code" to saved.value.code, "name" to name, "revision" to saved.revision)
        return put("$units/catalog/material/$material", body, status)
    }
    private fun inUse(material: UUID, actor: RequestPostProcessor = admin) =
        get("$units/purchases/summary?materialId=$material", actor)["priceInUse"]

    /** O preço em uso como a API o devolve; a compra traz o fornecedor dela, a Madeireira de [purchase]. */
    private fun shown(unitPrice: String, source: String, date: Any): JsonNode {
        val supplier = if (source == "purchase") "\"Madeireira\"" else "null"
        return json.readTree("""{"unitPrice":"$unitPrice","source":"$source","date":"$date","supplier":$supplier}""")
    }
    private fun audited(material: UUID): List<String?> = db.queryForList(
        "select reason from access_audit where action='purchasing.price.change' and target=? order by id",
        String::class.java,
        "$plant/$material",
    )
    private val today by lazy { calendar.today(PlantId(plant)) }

    /** Composição, 1.3: gravar o preço audita o valor anterior e publica o fato; repetir o valor não grava, não audita, não publica. */
    @Test fun aTypedPriceIsAuditedWithThePreviousValueAndARepeatChangesNothing(events: ApplicationEvents) {
        val material = material()
        assertEquals(shown("35.90", "typed", today), price(material, "35.9"))
        val first = stored(material, "set_at", LocalDateTime::class.java)
        assertEquals(shown("35.90", "typed", today), price(material, "35.90"))
        assertEquals(first, stored(material, "set_at", LocalDateTime::class.java))
        assertEquals(shown("40.00", "typed", today), price(material, "40"))
        assertEquals(listOf("Placa de MDF: sem preço -> 35.90", "Placa de MDF: 35.90 -> 40.00"), audited(material))
        assertEquals(2, events.stream(MaterialPriceChanged::class.java).filter { it.materialId == material }.count())
        for (text in listOf("1.001", "-1", "1,5", 40)) price(material, text, 400)
        // Revalidação R3B: acima do teto, o motivo diz o teto, como a tela.
        assertEquals(
            "Informe o preço por unidade de até R$ 1.000.000.000,00.",
            price(material, "99999999999999", 400)["error"].stringValue(),
        )
        assertEquals(shown("40.00", "typed", today), inUse(material))
        assertEquals("Material ausente.", price(UUID.randomUUID(), "1", 404)["error"].stringValue())
    }

    /**
     * Composição, 1.3 e correção 1: vale o mais recente entre a última compra e o digitado; no empate, a compra. Repetir o
     * preço que uma compra passou para trás grava de novo, com novo instante, audita e publica; repetir o que está em uso, não.
     */
    @Test fun thePriceInUseFollowsTheNewestOfTheLastPurchaseAndTheTypedPrice(events: ApplicationEvents) {
        val material = material()
        assertTrue(inUse(material).isNull)
        purchase(material, "2026-11-05", "125")
        assertEquals(shown("12.50", "purchase", "2026-11-05"), inUse(material))
        price(material, "11")
        assertEquals(shown("11.00", "typed", today), inUse(material))
        // O preço passa a ter sido digitado antes da compra de 05/11: a compra fica à frente dele.
        db.update("update material_price set set_at='2026-11-01 12:00:00' where plant_id=? and material_id=?", plant, material)
        assertEquals(shown("12.50", "purchase", "2026-11-05"), inUse(material))
        assertEquals(shown("11.00", "typed", today), price(material, "11"))
        assertTrue(stored(material, "set_at", LocalDateTime::class.java) > LocalDateTime.parse("2026-11-02T00:00"))
        assertEquals(listOf("Placa de MDF: sem preço -> 11.00", "Placa de MDF: 11.00 -> 11.00"), audited(material))
        // Compra no mesmo dia: repetir o preço grava e audita, mas a compra continua valendo, e a resposta diz isso.
        purchase(material, today.toString(), "130")
        assertEquals(shown("13.00", "purchase", today), price(material, "11"))
        val repeated = "Placa de MDF: 11.00 -> 11.00"
        assertEquals(listOf("Placa de MDF: sem preço -> 11.00", repeated, repeated), audited(material))
        assertEquals(3, events.stream(MaterialPriceChanged::class.java).filter { it.materialId == material }.count())
    }

    /** Alterar o preço pede `purchases.write` e o campo `purchases.data.prices`; sem o campo, o resumo vem sem o preço em uso. */
    @Test fun onlyWhoSeesPricesChangesThem() {
        val material = material()
        price(material, "7.25")
        val buyer = person("purchases.open", "purchases.write")
        assertTrue(inUse(material, buyer).isNull)
        price(material, "8", 403, buyer)
        val pricing = person("purchases.open", "purchases.data.prices")
        assertEquals(shown("7.25", "typed", today), inUse(material, pricing))
        price(material, "8", 403, pricing)
        assertEquals(
            shown("8.00", "typed", today),
            price(material, "8", actor = person("purchases.open", "purchases.write", "purchases.data.prices")),
        )
    }

    /** Decisão de 11/12: a compra de valor total zero puxaria o custo médio para baixo e é recusada; um centavo grava. */
    @Test fun aPurchaseWorthNothingIsRefusedAndOneCentIsRecorded() {
        val material = material()
        for (zero in listOf("0", "0.00")) {
            val refusal = put(
                "$units/purchases/${UUID.randomUUID()}",
                mapOf(
                    "materialId" to material,
                    "unitId" to unit,
                    "quantity" to "10",
                    "amount" to zero,
                    "date" to "2026-11-27",
                    "supplier" to "Madeireira",
                ),
                400,
            )
            assertEquals(Text.sentence(PurchaseOrder.ZERO_AMOUNT), refusal["error"].stringValue())
        }
        assertTrue(get("$units/purchases/summary?materialId=$material")["average"].isNull)
        purchase(material, "2026-11-27", "0.01")
        assertEquals("0.01", get("$units/purchases/summary?materialId=$material")["amount"].stringValue())
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/purchases/prices/{materialId}")
    fun competingEqualPricesAuditOnce() {
        val material = material()
        val command = Command(HttpMethod.PUT, "$prices/$material", """{"unitId":"$unit","unitPrice":"7.25"}""")
        assertEquals(listOf(200, 200), mvc.race(admin, command, command))
        assertEquals(listOf("Placa de MDF: sem preço -> 7.25"), audited(material))
    }

    private fun <T : Any> stored(material: UUID, column: String, type: Class<T>): T =
        db.one("select $column from material_price where plant_id=? and material_id=?", type, plant, material)

    /**
     * Composição, 1.2 e correção 1: o custo do inventário inicial é, na produção, um preço digitado num instante fixo (meio-dia
     * UTC de 31/12/1999), anterior a qualquer data de compra aceita (`BusinessDate.FIRST`, 01/01/2000): a compra vence, inclusive
     * a lançada depois com data passada.
     */
    @Test fun theOpeningCostIsATypedPriceOlderThanEveryPurchase() {
        val opened = material()
        db.update(
            """insert into material_price (plant_id,material_id,unit_price,set_at,actor_subject,actor_issuer)
                values (?,?,35.90,'1999-12-31 12:00:00','inventario','ensaio')""",
            plant,
            opened,
        )
        assertEquals(shown("35.90", "typed", "1999-12-31"), inUse(opened))
        purchase(opened, "2000-01-01")
        assertEquals(shown("10.00", "purchase", "2000-01-01"), inUse(opened))
    }

    /** O preço digitado vale por unidade do material: com ele gravado, a unidade não troca, e o resto do cadastro continua editável. */
    @Test fun aMaterialWithAPriceKeepsItsUnit() {
        val material = material()
        val kilo = item(Kind.UNIT, "Quilo")
        for (free in listOf(kilo, unit)) edit(material, free)
        price(material, "7.90")
        assertEquals(
            "Este material já está em ficha publicada ou tem preço nesta unidade. Para usar outra unidade, cadastre um material novo.",
            edit(material, kilo, 409)["error"].stringValue(),
        )
        edit(material, unit, name = "Placa de MDF crua")
        assertEquals(shown("7.90", "typed", today), inUse(material))
    }

    /** O pedido diz a unidade que a tela mostrava: trocada a unidade do material, o preço na anterior é recusado e nada é gravado. */
    @Test fun aPriceInTheFormerUnitIsRefused() {
        val material = material()
        val kilo = item(Kind.UNIT, "Quilo")
        edit(material, kilo)
        val refused = price(material, "7.90", 409)["error"].stringValue()
        assertEquals("A unidade do material mudou. Atualize a tela e informe o preço de novo.", refused)
        assertTrue(inUse(material).isNull)
        assertEquals(emptyList<String?>(), audited(material))
        assertEquals(shown("7.90", "typed", today), price(material, "7.90", unitId = kilo))
    }

    /**
     * Dia na fábrica, A1-24: o preço digitado não conta como uso. O material só com preço sai do cadastro e leva o preço junto;
     * o que foi comprado continua recusado.
     */
    @Test fun aMaterialWithOnlyATypedPriceIsDeletedWithItsPrice() {
        val remove = { material: UUID, status: Int ->
            val response = mvc.delete("$units/catalog/material/$material") { with(admin) }.andReturn().response
            assertEquals(status, response.status, response.contentAsString)
            response.contentAsString
        }
        val priced = material()
        price(priced, "7.90")
        remove(priced, 204)
        val left = "select count(*) from material_price where material_id=?"
        assertEquals(0, db.queryForObject(left, Int::class.java, priced))
        val bought = material()
        price(bought, "7.90")
        purchase(bought, today.toString())
        assertTrue(remove(bought, 409).contains("já foi usado em outros registros"))
        assertEquals(1, db.queryForObject(left, Int::class.java, bought))
    }
}
