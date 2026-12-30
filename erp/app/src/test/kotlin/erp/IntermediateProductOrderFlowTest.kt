package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.harness.QueryLog
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Composição, Fase 6: a OS de produto intermediário, aberta pela ficha publicada do produto intermediário (sem produto de mentira), na fábrica eduk
 * semeada. Cadastros, fichas, saldo e OS nascem dentro da transação do teste, e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class IntermediateProductOrderFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
    val db: JdbcTemplate,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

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
    private val raw by lazy { item(Kind.MATERIAL, "Placa crua", plate) }
    private val paint by lazy { item(Kind.MATERIAL, "Tinta branca", liter) }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate, intermediateProduct = true) }

    private fun put(path: String, body: Any? = null): MockHttpServletResponse = mvc.put(path) {
        with(admin)
        if (body != null) {
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }.andReturn().response

    private fun post(path: String, body: Any): MockHttpServletResponse = mvc.post(path) {
        with(admin)
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }.andReturn().response

    private fun ok(response: MockHttpServletResponse): JsonNode {
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun read(path: String): JsonNode = ok(mvc.get(path) { with(admin) }.andReturn().response)

    private fun line(material: Item, perUnit: String) =
        IntermediateProductMaterial(material.id, checkNotNull(material.value.unitId), BigDecimal(perUnit))

    /** A Placa branca pintada: 1 placa crua e 0,15 L de tinta por placa, pintada em 10 minutos. */
    private fun publishIntermediateProduct() = publishIntermediateProduct(painted, line(raw, "1"), line(paint, "0.15"))

    private fun publishIntermediateProduct(intermediateProduct: Item, vararg inputs: IntermediateProductMaterial) {
        val sheet = IntermediateProductSheet(inputs.toList(), listOf(RouteStep("Pintura")), mapOf("Pintura" to BigDecimal.TEN))
        val path = "$units/intermediate-products/${intermediateProduct.id}"
        val draft = ok(post("$path/drafts", sheet))["id"].stringValue()
        ok(post("$path/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    private fun stockOf(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun JsonNode.rows(vararg fields: String) = values().map { row ->
        fields.map { row[it]?.takeUnless { node -> node.isNull }?.asString() }
    }

    private fun ids(path: String) = read(path).values().map { it["productId"].stringValue() }

    /**
     * Composição, 6.1: a ficha publicada do produto intermediário aparece entre os produtos da OS, com a unidade dele, e abre a OS de
     * produto intermediário: uma peça com o nome do produto intermediário (1 por unidade, sem peça cadastrada), as matérias-primas e o próprio
     * produto intermediário como destino. A peça sem cadastro não quebra o Kanban, a separação (recusa: a OS não produz kits), Terceiros
     * (a peça não vai, nem o kit) e o Planejamento (que lista e calcula só fichas de kit).
     */
    @Test fun theIntermediateProductSheetOpensAnOrderThatProducesTheIntermediateProduct() {
        publishIntermediateProduct()
        val listed = read("$orders/products").single { it["productId"].stringValue() == painted.id.toString() }
        assertEquals(
            listOf("Placa branca pintada", plate.value.code),
            listOf(listed["name"].stringValue(), listed["outputUnitCode"].stringValue()),
        )
        val id = UUID.randomUUID()
        val order = ok(put("$orders/$id", mapOf("productId" to painted.id, "version" to 1, "quantity" to 4)))
        assertEquals(listOf(listOf("Placa branca pintada", "1", null)), order["pieces"].rows("name", "perKit", "partId"))
        assertEquals(
            listOf(listOf("Placa crua", "4"), listOf("Tinta branca", "0.6")),
            read("$orders/$id/materials").rows("name", "required"),
        )
        assertEquals(painted.id.toString(), order["output"]["materialId"].stringValue())
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        assertTrue(read("$orders/kanban").any { it["orderId"].stringValue() == id.toString() })
        assertEquals(409, put("$units/planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 1)).status)
        val choice = read("$units/outsourcing/orders").single { it["id"].stringValue() == id.toString() }
        assertEquals(listOf(listOf("Placa branca pintada", "false")), choice["pieces"].rows("name", "registered"))
        // A1-42: a OS de produto intermediário não produz kits, e a tela não oferece o serviço por kit.
        assertFalse(choice["kits"].booleanValue())
        val dispatch = mapOf(
            "orderId" to id,
            "pieceIndex" to 0,
            "stepIndex" to 0,
            "quantity" to 1,
            "date" to "2026-12-08",
            "partner" to "Pintura",
            "unitPrice" to "1.00",
        )
        for (unit in listOf("piece", "kit")) {
            assertEquals(409, put("$units/outsourcing/${UUID.randomUUID()}", dispatch + ("contractUnit" to unit)).status)
        }
        val kits = put("$units/outsourcing/${UUID.randomUUID()}", dispatch + ("contractUnit" to "kit")).contentAsString
        assertTrue(kits.contains("A OS de produto intermediário não monta produto: envie as peças dela por peça"), kits)
        assertTrue(painted.id.toString() !in ids("$units/planning/products"))
        val capacity = mvc.get("$units/planning/products/${painted.id}/versions/1/capacity") { with(admin) }.andReturn().response
        assertEquals(404, capacity.status)
        assertTrue(painted.id.toString() !in ids("$units/costs/products"))
    }

    /** Os preços do plano (R$ 39,60 a placa crua e R$ 30,00 o litro de tinta) e R$ 30,00 a hora de pintura: R$ 49,10 a placa. */
    private fun prices() {
        ok(put("$units/purchases/prices/${raw.id}", mapOf("unitId" to raw.value.unitId, "unitPrice" to "39.60")))
        ok(put("$units/purchases/prices/${paint.id}", mapOf("unitId" to paint.value.unitId, "unitPrice" to "30")))
        ok(put("$units/costs/stage-rates", mapOf("Pintura" to "30")))
    }

    private fun createIntermediateProductOrder(quantity: Int, intermediateProduct: Item = painted): UUID = UUID.randomUUID().also {
        ok(put("$orders/$it", mapOf("productId" to intermediateProduct.id, "version" to 1, "quantity" to quantity)))
    }

    /** Produz a OS de produto intermediário [id] inteira e a confere, com a estimativa sugerida, que devolve. */
    private fun finish(id: UUID, quantity: Int): String {
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to quantity, TOOK)))
        val costs = "$units/costs/internal-orders/$id"
        val suggestion = read(costs)["suggestion"]
        ok(put("$costs/estimate", listOf("unitCost", "source").associateWith { suggestion[it].stringValue() }))
        ok(put("$orders/$id/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to quantity, "lost" to 0)))
        return suggestion["unitCost"].stringValue()
    }

    /**
     * Composição, 6.2: sem estimativa, a OS de produto intermediário traz preenchido o custo calculado da ficha dele (R$ 49,10, a precisão
     * cheia só arredonda na exibição) com a origem "Ficha do produto intermediário V1"; sem preço, nada a sugerir. A estimativa registrada
     * segue a mesma regra de antes, e a sugestão some.
     */
    @Test fun theIntermediateProductOrderEstimateComesFilledWithTheCalculatedCost() {
        publishIntermediateProduct()
        val costs = "$units/costs/internal-orders/${createIntermediateProductOrder(4)}"
        assertTrue(read(costs)["suggestion"].isNull)
        prices()
        val suggestion = read(costs)["suggestion"]
        val expected = listOf("49.10", "Ficha do produto intermediário V1")
        assertEquals(expected, listOf(suggestion["unitCost"].stringValue(), suggestion["source"].stringValue()))
        ok(put("$costs/estimate", mapOf("unitCost" to "49.10", "source" to "Ficha do produto intermediário V1")))
        val estimated = read(costs)
        assertEquals(expected, listOf(estimated["estimatedUnitCost"].stringValue(), estimated["estimateSource"].stringValue()))
        assertTrue(estimated["suggestion"].isNull)
    }

    private val box by lazy { item(Kind.UNIT, "CX") }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val village by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }

    /** A Vila Natalina 2 do plano, de peças cortadas na placa pintada: 1 Chalé (33 por placa), 2 Casinhas (49) e a caixa. */
    private fun publishVillage() {
        val (chalet, house) = item(Kind.PART, "Chalé A Branca") to item(Kind.PART, "Casinha Branca")
        for ((part, perPlate) in listOf(chalet to 33, house to 49)) {
            val draft = parts.create(group, part.id, cutPart(painted, perPlate))
            parts.publish(group, part.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
        }
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
        )
        val draft = ok(post("$units/products/${village.id}/drafts", kit))["id"].stringValue()
        ok(post("$units/products/${village.id}/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    /**
     * Composição, 6.3 (o laço inteiro): a OS de 100 Vilas liberada com falta de 4 PL de Placa branca pintada abre a OS de
     * produto intermediário pela falta, 4 PL (o "Criar OS de produto intermediário (4 PL)" da tela); ela produz, a conferência põe as 4 PL no estoque,
     * a OS das Vilas reserva sozinha o que faltava (5.7) e o aviso some.
     */
    @Test fun theIntermediateProductOrderOpenedFromTheShortageCoversIt() {
        publishIntermediateProduct()
        publishVillage()
        prices()
        stockOf(painted, plate, "6")
        stockOf(carton, box, "100")
        val kits = "$orders/${UUID.randomUUID()}"
        ok(put(kits, mapOf("productId" to village.id, "version" to 1, "quantity" to 100)))
        val line = ok(put("$kits/release", mapOf("withShortage" to true)))["shortages"].single()
        assertEquals(listOf(painted.id.toString(), "4"), listOf(line["materialId"].stringValue(), line["quantity"].stringValue()))
        val id =
            createIntermediateProductOrder(BigDecimal(line["quantity"].stringValue()).setScale(0, RoundingMode.CEILING).intValueExact())
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        assertEquals("49.10", finish(id, 4))
        val covered = read(kits)
        assertEquals("released" to null, covered["status"].stringValue() to covered["shortages"])
        val balance = read("$units/stock/materials/${painted.id}")
        assertEquals(listOf("10", "10", "0"), listOf("physical", "reserved", "available").map { balance[it].stringValue() })
    }

    /**
     * ADR 0027, o caso do cliente: com a placa branca do estoque ele faz a verde. A OS de 4 verdes sai com falta de 4 brancas; a
     * OS das brancas, aberta pela falta, é produzida e conferida, e a das verdes reserva sozinha as 4. Ela baixa as brancas, põe
     * as verdes no estoque e sugere R$ 60,10, a soma dos dois níveis.
     */
    @Test fun anIntermediateProductMadeOfAnotherIsProducedFromTheStockOfTheFirst() {
        val green = item(Kind.MATERIAL, "Placa verde", plate, intermediateProduct = true)
        val greenPaint = item(Kind.MATERIAL, "Tinta verde", liter)
        publishIntermediateProduct()
        publishIntermediateProduct(green, line(painted, "1"), line(greenPaint, "0.10"))
        prices()
        ok(put("$units/purchases/prices/${greenPaint.id}", mapOf("unitId" to greenPaint.value.unitId, "unitPrice" to "60")))
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        stockOf(greenPaint, liter, "1")
        val second = createIntermediateProductOrder(4, green)
        val shortage = ok(put("$orders/$second/release", mapOf("withShortage" to true)))["shortages"].single()
        assertEquals(listOf(painted.id.toString(), "4"), listOf("materialId", "quantity").map { shortage[it].stringValue() })
        val first = createIntermediateProductOrder(4)
        ok(put("$orders/$first/release"))
        assertEquals("49.10", finish(first, 4))
        fun balance(material: Item) = read("$units/stock/materials/${material.id}").let { stock ->
            listOf("physical", "reserved", "available").map { stock[it].stringValue() }
        }
        assertEquals(null, read("$orders/$second")["shortages"])
        assertEquals(listOf("4", "4", "0"), balance(painted))
        assertEquals("60.10", finish(second, 4))
        assertEquals(listOf(listOf("0", "0", "0"), listOf("4", "0", "4")), listOf(painted, green).map(::balance))
        assertEquals(listOf("0.6", "0", "0.6"), balance(greenPaint))
    }

    /**
     * Dia na fábrica, A2-14 e R2-05: a faixa "Faltam materiais" pergunta pelas OS abertas do produto intermediário antes de oferecer outra.
     * Vêm as em rascunho e as liberadas que ainda entregam, da mais nova para a mais antiga, com número, lote, situação e quanto
     * ainda entregam (o rascunho, o lote; a liberada, o que resta a conferir: 6 − 1 perdida na Pintura − 3 conferidas = 2); a
     * liberada com tudo conferido, a OS de kits e a de outro produto, não.
     */
    @Test fun theOpenOrdersOfAnIntermediateProductAreListedForTheShortageNotice() {
        publishIntermediateProduct()
        publishVillage()
        prices()
        val open = "$orders/open?productId=${painted.id}"
        assertEquals(emptyList<JsonNode>(), read(open).values().toList())
        ok(put("$orders/${UUID.randomUUID()}", mapOf("productId" to village.id, "version" to 1, "quantity" to 10)))
        val first = createIntermediateProductOrder(6)
        stockOf(raw, plate, "6")
        stockOf(paint, liter, "1")
        ok(put("$orders/$first/release"))
        val second = createIntermediateProductOrder(2)
        fun listed() = read(open).values().map { order ->
            listOf("id", "quantity", "status", "remaining").map { order[it].asString() }
        }
        assertEquals(listOf(listOf("$second", "2", "draft", "2"), listOf("$first", "6", "released", "6")), listed())
        assertTrue(read(open).values().all { it["number"].asLong() > 0 })
        val cut = mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 5, "lost" to 1, TOOK)
        ok(put("$orders/$first/reports/${UUID.randomUUID()}", cut))
        ok(put("$units/costs/internal-orders/$first/estimate", mapOf("unitCost" to "10", "source" to "Ensaio")))
        ok(put("$orders/$first/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 3, "lost" to 0)))
        assertEquals(listOf(listOf("$second", "2", "draft", "2"), listOf("$first", "6", "released", "2")), listed())
        ok(put("$orders/$first/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 2, "lost" to 0)))
        assertEquals(listOf(listOf("$second", "2", "draft", "2")), listed())
    }

    /** Cada leitura serve todas as OS abertas do produto: com três liberadas são as mesmas de uma. */
    @Test fun theOpenOrdersOfAnIntermediateProductAreReadTogether() {
        publishIntermediateProduct()
        prices()
        stockOf(raw, plate, "6")
        stockOf(paint, liter, "1")
        fun release() = ok(put("$orders/${createIntermediateProductOrder(2)}/release"))
        fun reads(open: Int): Int {
            val result = mvc.get("$orders/open?productId=${painted.id}") { with(admin) }.andReturn()
            assertEquals(open, ok(result.response).size())
            return QueryLog.of(result.request).size
        }
        release()
        val one = reads(1)
        repeat(2) { release() }
        assertEquals(one, reads(3))
    }

    /**
     * Excedente do produto intermediário (estoque de peças, Peças 5): no meio do roteiro ele só segue, porque não há produto intermediário pela
     * metade; pronto, entra pela conferência no estoque do próprio produto intermediário, além do lote. 4 placas mais 2 de excedente: a
     * conferência aceita 6, nunca 7.
     */
    @Test fun readyIntermediateProductExcessEntersThroughTheCheck() {
        val sheet = IntermediateProductSheet(listOf(line(raw, "1"), line(paint, "0.15")), listOf(RouteStep("Corte"), RouteStep("Pintura")))
        val path = "$units/intermediate-products/${painted.id}"
        val draft = ok(post("$path/drafts", sheet))["id"].stringValue()
        ok(post("$path/drafts/$draft/publication", mapOf("revision" to 1)))
        val id = createIntermediateProductOrder(4)
        stockOf(raw, plate, "6")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        assertTrue(read("$orders/$id/execution")["intermediateProduct"].booleanValue())
        fun report(step: Int, excessTo: String) = put(
            "$orders/$id/reports/${UUID.randomUUID()}",
            mapOf("pieceIndex" to 0, "stepIndex" to step, "quantity" to 4, "excess" to 2, "excessTo" to excessTo, TOOK),
        )
        val refused = report(0, "stock")
        assertEquals(409, refused.status)
        assertTrue("O excedente do produto intermediário só vai ao estoque pronto" in refused.contentAsString)
        ok(report(0, "next"))
        ok(report(1, "stock"))
        ok(put("$units/costs/internal-orders/$id/estimate", mapOf("unitCost" to "10", "source" to "Ensaio")))
        val receipts = "$orders/$id/finished-receipts"
        // A tela conta o excedente pronto no que falta conferir: o formulário aceita 6, como a regra.
        assertEquals(6, read(receipts)["remaining"].intValue())
        assertEquals(409, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 7, "lost" to 0)).status)
        ok(put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 6, "lost" to 0)))
        assertEquals(0, read(receipts)["remaining"].intValue())
        assertEquals("6", read("$units/stock/materials/${painted.id}")["physical"].stringValue())
    }

    /**
     * Dia na fábrica, A2-20: antes da estimativa de custo, a conferência avisa que ela falta (`estimateMissing`), para quem
     * confere saber antes da recusa; registrada, o aviso sai. A placa perdida na pintura não fica como "restante a conferir":
     * 4 placas, 1 perdida no roteiro, 2 aprovadas e 1 com avaria fecham a conta, e conferir mais uma é recusado.
     */
    @Test fun theCheckWarnsOfTheMissingEstimateAndTheRouteLossIsNotLeftToCheck() {
        publishIntermediateProduct()
        val id = createIntermediateProductOrder(4)
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 3, "lost" to 1, TOOK)))
        val receipts = "$orders/$id/finished-receipts"
        assertEquals(listOf(true, 3), read(receipts).let { listOf(it["estimateMissing"].booleanValue(), it["remaining"].intValue()) })
        ok(put("$units/costs/internal-orders/$id/estimate", mapOf("unitCost" to "10", "source" to "Ensaio")))
        assertEquals(false, read(receipts)["estimateMissing"].booleanValue())
        ok(put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 2, "lost" to 1)))
        assertEquals(listOf(2, 1, 0), read(receipts).let { b -> listOf("received", "lost", "remaining").map { b[it].intValue() } })
        assertEquals(409, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 1, "lost" to 0)).status)
    }

    /**
     * ADR 0021: a OS de produto intermediário conta na Produtividade com os minutos por unidade da ficha dele. A etapa sem setor soma na
     * linha própria, e a placa perdida não produz: 3 boas de 10 min são 30 min a mais.
     */
    @Test fun theIntermediateProductOrderCountsInProductivity() {
        publishIntermediateProduct()
        val id = createIntermediateProductOrder(4)
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
        val fields = listOf("good", "lost", "producedMinutes", "untimed")
        fun totals() = read("$units/productivity?from=$today&until=$today")["rows"].values().let { rows ->
            fields.map { field -> rows.sumOf { it[field].longValue() } }
        }
        val before = totals()
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 3, "lost" to 1, TOOK)))
        assertEquals(listOf(3L, 1L, 30L, 0L), totals().zip(before) { after, earlier -> after - earlier })
    }

    /**
     * Dia na fábrica, A2-25: cada matéria-prima sai na etapa marcada nela, como o insumo da peça: com 2 placas cortadas, o
     * corte pede só a placa crua e a pintura, só a tinta.
     */
    @Test fun eachStepOfTheIntermediateProductOrderAsksOnlyForItsOwnMaterial() {
        val route = listOf(RouteStep("Corte"), RouteStep("Pintura"))
        val sheet = IntermediateProductSheet(listOf(line(raw, "1"), line(paint, "0.15").copy(step = "Pintura")), route)
        val path = "$units/intermediate-products/${painted.id}"
        ok(post("$path/drafts/${ok(post("$path/drafts", sheet))["id"].stringValue()}/publication", mapOf("revision" to 1)))
        val id = createIntermediateProductOrder(4)
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 2, TOOK)))
        val steps = read("$orders/$id/execution")["pieces"].single()["steps"].values()
        assertEquals(
            listOf(listOf("Placa crua"), listOf("Tinta branca")),
            steps.map { step -> step["planned"].values().map { it["name"].stringValue() } },
        )
    }

    /**
     * O pedido do cliente: com "1 L rende 270 placas", a OS de 10 placas reserva e baixa 0,037037 L, e não o litro inteiro; a de
     * 270, exatamente 1 L. O custo divide sem arredondar: a R$ 270,00 o litro, a tinta custa R$ 1,00 por placa.
     */
    @Test fun theYieldOfTheRawMaterialReservesAndConsumesTheExactFraction() {
        val paintYield = line(paint, "1").copy(perUnit = null, unitsYielded = 270)
        val sheet =
            IntermediateProductSheet(listOf(line(raw, "1"), paintYield), listOf(RouteStep("Pintura")), mapOf("Pintura" to BigDecimal.TEN))
        val path = "$units/intermediate-products/${painted.id}"
        ok(post("$path/drafts/${ok(post("$path/drafts", sheet))["id"].stringValue()}/publication", mapOf("revision" to 1)))
        prices()
        ok(put("$units/purchases/prices/${paint.id}", mapOf("unitId" to paint.value.unitId, "unitPrice" to "270")))
        assertEquals("45.60", read("$units/costs/items/${painted.id}?method=average")["cost"]["total"].stringValue())
        fun required(id: UUID) = read("$orders/$id/materials").rows("name", "required").last()
        assertEquals(listOf("Tinta branca", "1"), required(createIntermediateProductOrder(270)))
        val id = createIntermediateProductOrder(10)
        assertEquals(listOf("Tinta branca", "0.037037"), required(id))
        stockOf(raw, plate, "10")
        stockOf(paint, liter, "0.04")
        ok(put("$orders/$id/release"))
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 9, "lost" to 1, TOOK)))
        val used = read("$orders/$id/execution")["materials"].rows("name", "consumed", "remaining").last()
        assertEquals(listOf("Tinta branca", "0.037037", "0"), used)
    }

    /** Uma conta da fábrica com só as [keys] na unidade inteira, sem administrar. */
    private fun person(name: String, vararg keys: String) = UUID.randomUUID().let { id ->
        val issuer = System.getenv("OIDC_ISSUER")
        db.update("insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)", id, group.value, issuer, id.toString(), name)
        db.update("insert into user_policy(plant_id,account_id) values('eduk',?)", id)
        for (key in keys) {
            db.update("insert into person_rule(plant_id,account_id,permission_key,decision) values('eduk',?,?,'allow')", id, key)
        }
        jwt().jwt { it.subject(id.toString()).issuer(issuer) }
    }

    /**
     * Dia na fábrica, A2-23 e A2-24: ao encerrar a OS de produto intermediário, o ERP calcula o custo apurado: o material baixado (4 placas
     * a R$ 39,60 e 0,6 L de tinta a R$ 30,00), os minutos da pintura (4 placas, 3 boas e 1 perdida, × 10 min) a R$ 30,00/h e a
     * perda do encerramento (0,1 L de tinta): R$ 196,40 antes da perda e R$ 199,40 com ela. Quem vê custos lê o calculado sem a
     * perda e o custo médio dos materiais, para somar a perda digitada; o PCP, que encerra sem ver custos, não lê o valor nem o
     * informa, e o encerramento dele grava o calculado. Sem terceiros (a peça do produto intermediário não vai a eles), o serviço é R$ 0,00.
     * A OS de kits não tem custo de encerramento a ler (404).
     */
    @Test fun closingTheIntermediateProductOrderRecordsTheCalculatedCost() {
        val painting = RouteStep("Pintura", parameters = listOf(StepParameter(ParameterKind.TIME, "Tempo", minutes = BigDecimal.TEN)))
        val sheet = IntermediateProductSheet(listOf(line(raw, "1"), line(paint, "0.15")), listOf(painting))
        val path = "$units/intermediate-products/${painted.id}"
        ok(post("$path/drafts/${ok(post("$path/drafts", sheet))["id"].stringValue()}/publication", mapOf("revision" to 1)))
        prices()
        val id = createIntermediateProductOrder(4)
        stockOf(raw, plate, "4")
        stockOf(paint, liter, "1")
        ok(put("$orders/$id/release"))
        ok(put("$orders/$id/reports/${UUID.randomUUID()}", mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to 3, "lost" to 1, TOOK)))
        ok(put("$units/costs/internal-orders/$id/estimate", mapOf("unitCost" to "49.10", "source" to "Ficha do produto intermediário V1")))
        val pcp = person("PCP", "orders.open", "orders.close")
        assertEquals(403, mvc.get("$orders/$id/closure-cost") { with(pcp) }.andReturn().response.status)
        val estimate = read("$orders/$id/closure-cost")
        assertEquals(listOf("196.40", "0.00"), listOf(estimate["total"].stringValue(), estimate["service"].stringValue()))
        publishVillage()
        val kits = UUID.randomUUID().also { ok(put("$orders/$it", mapOf("productId" to village.id, "version" to 1, "quantity" to 10))) }
        assertEquals(404, mvc.get("$orders/$kits/closure-cost") { with(admin) }.andReturn().response.status)
        assertEquals(0, estimate["unitCosts"][paint.id.toString()].asString().toBigDecimal().compareTo(BigDecimal(30)))
        fun close(body: Map<String, Any>) = mvc.put("$orders/$id/closure") {
            with(pcp)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andReturn().response
        val closure = mapOf("reason" to "Lote pintado", "materials" to listOf(mapOf("materialId" to paint.id, "quantity" to "0.1")))
        assertEquals(403, close(closure + ("totalCost" to "150")).status)
        ok(close(closure))
        assertEquals("199.40", read("$units/costs/internal-orders/$id")["finalTotal"].stringValue())
    }
}
