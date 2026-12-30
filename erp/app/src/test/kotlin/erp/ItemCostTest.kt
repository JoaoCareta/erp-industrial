package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.IntermediateProductSheetService
import erp.engineering.application.SheetService
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.production.api.MaterialCosts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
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
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.util.UUID

/** Composição, 2.5: o custo por unidade do produto intermediário, calculado da ficha publicada ou do rascunho salvo, nunca digitado. */
@SpringBootTest
@AutoConfigureMockMvc
class ItemCostTest @Autowired constructor(
    val mvc: MockMvc,
    val db: JdbcTemplate,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val sheets: IntermediateProductSheetService,
    val productSheets: SheetService,
    val materialCosts: MaterialCosts,
) {
    private val account = UUID.randomUUID()
    private val group = "cost-group-$account"
    private val plant = "cost-plant-$account"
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

    private fun item(kind: Kind, name: String, unit: Item? = null, intermediateProduct: Boolean = false): Item {
        val family = unit?.let { catalog.save(GroupId(group), Kind.CATEGORY, ItemInput("F-$name", "Família $name"), null) }
        val input = ItemInput(name.uppercase(), name, if (unit == null) "contagem" else "", true, family?.id, unit?.id, intermediateProduct)
        return catalog.save(GroupId(group), kind, input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val liter by lazy { item(Kind.UNIT, "L") }
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }

    private fun line(material: Item, perUnit: String) =
        IntermediateProductMaterial(material.id, checkNotNull(material.value.unitId), perUnit.toBigDecimal())
    private fun sheet(paintPerUnit: String = "0.15", vararg more: IntermediateProductMaterial) = IntermediateProductSheet(
        listOf(line(raw, "1"), line(paint, paintPerUnit)) + more,
        listOf(RouteStep("Pintura")),
        mapOf("Pintura" to BigDecimal.TEN),
    )

    /** Publica a ficha da placa pintada; o rascunho seguinte fica salvo, sem publicar. */
    private fun publish(intermediateProduct: Item = painted, sheet: IntermediateProductSheet = sheet()): UUID {
        val draft = sheets.create(GroupId(group), intermediateProduct.id, sheet)
        sheets.publish(GroupId(group), intermediateProduct.id, draft.id, draft.revision, Actor("teste", "Direção"), PlantId("eduk"))
        return draft.id
    }

    private fun send(path: String, body: Any, status: Int = 200): JsonNode {
        val response = mvc.put(path) {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun cost(query: String, actor: RequestPostProcessor = admin, status: Int = 200, item: UUID = painted.id): JsonNode {
        val response = mvc.get("$units/costs/items/$item?$query") { with(actor) }.andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /** Os preços do plano (R$ 39,60 a placa crua e R$ 30,00 o litro de tinta) e R$ 30,00 a hora de pintura. */
    private fun prices() {
        send("$units/purchases/prices/${raw.id}", mapOf("unitPrice" to "39.60"))
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "30"))
        send("$units/costs/stage-rates", mapOf("Pintura" to "30"))
    }

    /** Conta gerenciada da fábrica com as [keys] liberadas na unidade inteira. */
    private fun person(vararg keys: String): RequestPostProcessor {
        val id = UUID.randomUUID()
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group, issuer, id.toString(), "Pessoa")
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, id)
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,?,'allow')", plant, id, key)
        }
        return jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    }

    @Test fun thePaintedPlateCostsItsRawMaterialsAndItsPainting() {
        publish()
        prices()
        for (method in listOf("last", "average")) {
            val cost = cost("method=$method")["cost"]
            assertEquals(method, cost["method"].stringValue())
            assertEquals(1, cost["version"].intValue())
            assertEquals("44.10", cost["materials"].stringValue())
            assertEquals("5.00", cost["labor"].stringValue())
            assertEquals("49.10", cost["total"].stringValue())
            assertEquals(listOf("39.60", "4.50"), cost["inputs"].values().map { it["amount"].stringValue() })
            assertEquals(listOf("Placa crua", "Tinta branca"), cost["inputs"].values().map { it["name"].stringValue() })
            assertEquals(listOf("PL", "L"), cost["inputs"].values().map { it["unitCode"].stringValue() })
            assertEquals("0.15", cost["inputs"][1]["quantity"].stringValue())
            assertEquals("""[{"name":"Pintura","minutes":"10","rate":"30.00","amount":"5.00"}]""", cost["stages"].toString())
            assertTrue(cost["missing"].isEmpty)
        }
        assertEquals("Confira o método de preço.", cost("method=media", status = 400)["error"].stringValue())
        assertEquals("Ficha publicada ausente.", cost("method=last", status = 404, item = raw.id)["error"].stringValue())
    }

    /**
     * ADR 0027: a placa verde é feita da branca (R$ 49,10), de 0,10 L de tinta verde a R$ 60,00 e de 10 minutos de pintura, e
     * custa R$ 60,10; a listrada, feita da verde, R$ 65,10. A ficha nova da branca muda o custo das de cima sem republicá-las. Sem
     * ficha publicada, a branca vale o preço em uso de Compras, e sem preço o custo fica indeterminado.
     */
    @Test fun anIntermediateProductMadeOfAnotherCostsEveryLevelBelow() {
        val greenPaint = item(Kind.MATERIAL, "Tinta verde", liter)
        val (green, striped) = listOf("Placa verde", "Placa listrada").map { item(Kind.MATERIAL, it, plate, intermediateProduct = true) }
        fun painting(vararg inputs: IntermediateProductMaterial) = sheet().copy(materials = inputs.toList())
        prices()
        send("$units/purchases/prices/${greenPaint.id}", mapOf("unitPrice" to "60"))
        publish(green, painting(line(painted, "1"), line(greenPaint, "0.10")))
        publish(striped, painting(line(green, "1")))
        fun total(item: Item) = cost("method=last", item = item.id)["cost"]
        assertEquals("""[{"gap":"price","name":"Placa branca pintada"}]""", total(striped)["missing"].toString())
        send("$units/purchases/prices/${painted.id}", mapOf("unitPrice" to "44"))
        assertEquals("55.00", total(green)["total"].stringValue())
        publish()
        assertEquals(listOf("49.10", "6.00"), total(green)["inputs"].values().map { it["amount"].stringValue() })
        assertEquals(listOf("49.10", "60.10", "65.10"), listOf(painted, green, striped).map { total(it)["total"].stringValue() })
        val average = materialCosts.average(GroupId(group), PlantId(plant), setOf(striped.id, raw.id))
        assertEquals(mapOf(striped.id to "65.1", raw.id to "39.6"), average.mapValues { it.value.toString() })
        publish(painted, sheet("0.25"))
        assertEquals(listOf("52.10", "63.10", "68.10"), listOf(painted, green, striped).map { total(it)["total"].stringValue() })
    }

    /** O rascunho salvo mostra o custo antes de publicar; a ficha publicada continua com o custo dela. */
    @Test fun theSavedDraftShowsItsCostBeforePublishing() {
        publish()
        prices()
        val primer = item(Kind.MATERIAL, "Primer", liter)
        val draft = sheets.create(GroupId(group), painted.id, sheet("0.30", line(primer, "0.05")))
        val cost = cost("method=last&draft=${draft.id}")["cost"]
        assertTrue(cost["version"].isNull)
        val amounts = cost["inputs"].values().map { it["amount"].takeUnless(JsonNode::isNull)?.stringValue() }
        assertEquals(listOf("39.60", "9.00", null), amounts)
        assertTrue(cost["materials"].isNull)
        assertTrue(cost["total"].isNull)
        assertEquals("""[{"gap":"price","name":"Primer"}]""", cost["missing"].toString())
        assertEquals("49.10", cost("method=last")["cost"]["total"].stringValue())
        assertEquals("Rascunho ausente.", cost("method=last&draft=${UUID.randomUUID()}", status = 404)["error"].stringValue())
    }

    /** Sem R$/hora da etapa o custo fica indeterminado, nunca zero; sem o campo de custos, a rota nem lê os preços. */
    @Test fun aMissingRateOrAHiddenCostShowsNoValue() {
        publish()
        send("$units/purchases/prices/${raw.id}", mapOf("unitPrice" to "39.60"))
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "30"))
        val cost = cost("method=last")["cost"]
        assertEquals("44.10", cost["materials"].stringValue())
        assertTrue(cost["labor"].isNull)
        assertTrue(cost["total"].isNull)
        assertEquals("""[{"gap":"rate","name":"Pintura"}]""", cost["missing"].toString())
        assertEquals("""{"cost":null}""", cost("method=last", person("costs.open")).toString())
        assertEquals("44.10", cost("method=last", person("costs.open", "costs.data.costs"))["cost"]["materials"].stringValue())
        cost("method=last", person("engineering.open"), 403)
    }

    /** Dado anterior à trava do cadastro: a unidade de [material] já tinha sido trocada. */
    private fun swapUnit(material: Item, unit: Item) = db.update("update item set unit_id=? where id=?", unit.id, material.id)

    private fun buy(material: Item, unit: Item) = send(
        "$units/purchases/${UUID.randomUUID()}",
        mapOf(
            "materialId" to material.id,
            "unitId" to unit.id,
            "quantity" to "10",
            "amount" to "396",
            "date" to "2026-11-05",
            "supplier" to "Madeireira",
        ),
    )

    /**
     * A placa comprada em PL antes de o cadastro passar a KG, numa ficha em KG: o preço está em outra unidade, e o custo fica
     * ausente, com o motivo, nunca um número. O preço digitado depois segue a unidade da conta de estoque, PL, e também não vale.
     */
    @Test fun aPurchaseMadeBeforeTheUnitChangedIsNoPrice() {
        val kilo = item(Kind.UNIT, "KG")
        buy(raw, plate)
        swapUnit(raw, kilo)
        send("$units/purchases/prices/${paint.id}", mapOf("unitPrice" to "30"))
        send("$units/costs/stage-rates", mapOf("Pintura" to "30"))
        publish(sheet = sheet().copy(materials = listOf(line(paint, "0.15"), IntermediateProductMaterial(raw.id, kilo.id, BigDecimal.ONE))))
        fun checkAbsent() {
            for (method in listOf("last", "average")) {
                val cost = cost("method=$method")["cost"]
                assertEquals(listOf("4.50", null), cost["inputs"].values().map { it["amount"].takeUnless(JsonNode::isNull)?.stringValue() })
                assertTrue(cost["total"].isNull)
                assertEquals("""[{"gap":"unit","name":"Placa crua"}]""", cost["missing"].toString())
            }
        }
        checkAbsent()
        send("$units/purchases/prices/${raw.id}", mapOf("unitPrice" to "39.60"))
        checkAbsent()
    }

    /** Sem conta de estoque, o preço digitado está na unidade do cadastro: a ficha publicada na unidade anterior não o usa. */
    @Test fun aTypedPriceDoesNotServeASheetInTheFormerUnit() {
        publish()
        prices()
        swapUnit(paint, item(Kind.UNIT, "ML"))
        assertEquals("""[{"gap":"unit","name":"Tinta branca"}]""", cost("method=last")["cost"]["missing"].toString())
    }

    /** A simulação do produto também diz o motivo do material direto cujo preço está em outra unidade. */
    @Test fun theSimulationSaysThePriceIsInAnotherUnit() {
        buy(raw, plate)
        val kilo = item(Kind.UNIT, "KG")
        swapUnit(raw, kilo)
        val kit = item(Kind.PRODUCT, "Painel")
        val sheet = Sheet(
            listOf(PieceLine(item(Kind.PART, "Moldura").id, 1, listOf(RouteStep("Montagem")))),
            listOf(MaterialLine(raw.id, kilo.id, BigDecimal.ONE)),
        )
        val draft = productSheets.create(GroupId(group), kit.id, sheet)
        val version = productSheets.publish(GroupId(group), kit.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        val response = mvc.post("$units/costs/products/${kit.id}/versions/$version/simulation") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(
                mapOf("method" to "last", "stages" to listOf(mapOf("name" to "Montagem", "rate" to "0")), "external" to "0"),
            )
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        val quote = json.readTree(response.contentAsString)
        assertTrue(quote["materials"].values().single()["amount"].isNull)
        assertTrue(quote["direct"].isNull)
        assertEquals("""[{"gap":"unit","name":"Placa crua"}]""", quote["missing"].toString())
    }

    /**
     * Composição, decisão 6: publicada a ficha, o custo do produto intermediário é calculado e o preço digitado em Compras é recusado.
     * O produto intermediário ainda sem ficha publicada continua aceitando o preço digitado, como o copiado do inventário.
     */
    @Test fun anIntermediateProductWithAPublishedSheetTakesNoTypedPrice() {
        send("$units/purchases/prices/${painted.id}", mapOf("unitPrice" to "44"))
        publish()
        val refused = send("$units/purchases/prices/${painted.id}", mapOf("unitPrice" to "45"), 409)
        val calculated = "O custo deste produto intermediário é calculado pela ficha publicada; ele não aceita preço digitado."
        assertEquals(calculated, refused["error"].stringValue())
        send("$units/purchases/prices/${raw.id}", mapOf("unitPrice" to "39.60"))
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    /**
     * Correção 1 da Fase 2: o kit que leva a placa pintada solta, como a Vila Natalina, preça a placa pelo custo calculado
     * da ficha publicada (R$ 49,10), nunca pelo preço digitado antes dela (R$ 44,00); Compras e Estoque deixam de mostrar
     * esse preço como em uso.
     */
    @Test fun theKitPricesThePaintedPlateByItsCalculatedCost() {
        send("$units/purchases/prices/${painted.id}", mapOf("unitPrice" to "44"))
        publish()
        prices()
        val kit = item(Kind.PRODUCT, "Vila Natalina")
        val sheet = Sheet(
            listOf(PieceLine(item(Kind.PART, "Chalé").id, 1, listOf(RouteStep("Montagem")))),
            listOf(MaterialLine(painted.id, plate.id, "0.5".toBigDecimal())),
        )
        val draft = productSheets.create(GroupId(group), kit.id, sheet)
        val version = productSheets.publish(GroupId(group), kit.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        val estimate = mapOf("method" to "last", "stages" to listOf(mapOf("name" to "Montagem", "rate" to "0")), "external" to "0")
        val response = mvc.post("$units/costs/products/${kit.id}/versions/$version/simulation") {
            with(admin)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(estimate)
        }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        val quote = json.readTree(response.contentAsString)
        val line = quote["materials"].values().single()
        assertEquals(listOf("49.10", "24.55"), listOf("unitCost", "amount").map { line[it].stringValue() })
        assertTrue(line["calculated"].booleanValue())
        assertEquals("24.55", quote["materialTotal"].stringValue())
        assertTrue(quote["missing"].isEmpty)
        val calculated = """{"unitPrice":null,"source":"calculated","date":null,"supplier":null}"""
        assertEquals(calculated, read("$units/purchases/summary?materialId=${painted.id}")["priceInUse"].toString())
        assertEquals(calculated, read("$units/stock/materials/${painted.id}")["priceInUse"].toString())
    }

    /** O custo médio para a Produção troca o produto intermediário com ficha publicada pelo custo calculado (R$ 49,10), como a simulação do kit. */
    @Test fun averageCostForProductionPricesTheIntermediateProductByItsCalculatedCost() {
        send("$units/purchases/prices/${painted.id}", mapOf("unitPrice" to "44"))
        publish()
        prices()
        val average = materialCosts.average(GroupId(group), PlantId(plant), setOf(painted.id, raw.id))
        assertEquals(mapOf(painted.id to "49.1", raw.id to "39.6"), average.mapValues { it.value.toString() })
    }
}
