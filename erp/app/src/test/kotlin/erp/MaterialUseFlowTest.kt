package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.PartSheetService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Composição, Fase 7: a baixa automática do material no apontamento, com a Vila Natalina 2 do plano na fábrica eduk semeada.
 * O Chalé leva a placa pintada no corte (33 por placa) e 0,5 g de cola na montagem; a Casinha, a placa no corte (49 por
 * placa); a caixa é item direto. Cadastros, fichas, saldo e OS nascem dentro da transação do teste.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaterialUseFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val parts: PartSheetService,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

    private fun item(kind: Kind, name: String, unit: Item? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, "contagem", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, if (unit != null) input.copy(dimension = "") else input, null)
    }

    private val plate by lazy { item(Kind.UNIT, "PL") }
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val gram by lazy { item(Kind.UNIT, "G") }
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val glue by lazy { item(Kind.MATERIAL, "Cola", gram) }
    private val product by lazy { item(Kind.PRODUCT, "Vila Natalina 2") }
    private val chalet by lazy { item(Kind.PART, "Chalé A Branca") }
    private val house by lazy { item(Kind.PART, "Casinha Branca") }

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

    private fun publishPart(part: Item, perPlate: Int, steps: List<String>, vararg others: PartInput) {
        val sheet = PartSheet(
            listOf(PartInput(painted.id, plate.id, plate = true)) + others,
            steps.map(::RouteStep),
            piecesPerPlate = perPlate,
            minutesPerCut = (perPlate * 2).toBigDecimal().movePointLeft(1),
        )
        val draft = parts.create(group, part.id, sheet)
        parts.publish(group, part.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    /** A Vila Natalina 2: 1 Chalé (placa no corte, cola na montagem), 2 Casinhas (placa no corte) e a caixa direta. */
    private fun publishVillage() {
        publishPart(chalet, 33, listOf("Corte Laser", "Montagem"), PartInput(glue.id, gram.id, "0.5".toBigDecimal(), "Montagem"))
        publishPart(house, 49, listOf("Corte Laser"))
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
        )
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1)))
    }

    private fun create(kits: Int): String {
        val id = UUID.randomUUID()
        ok(put("$orders/$id", mapOf("productId" to product.id, "version" to 1, "quantity" to kits)))
        return "$orders/$id"
    }

    private fun stockOf(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun balance(material: Item) =
        read("$units/stock/materials/${material.id}").let { b -> listOf("physical", "reserved", "available").map { b[it].stringValue() } }

    private fun report(order: String, piece: Int, step: Int, done: Int, adjustment: Pair<Item, String>? = null) = put(
        "$order/reports/${UUID.randomUUID()}",
        mapOf(
            "pieceIndex" to piece,
            "stepIndex" to step,
            "quantity" to done,
            "consumption" to adjustment?.let { (material, quantity) -> mapOf("materialId" to material.id, "quantity" to quantity) },
        ),
    )

    private fun used(order: String) = read("$order/execution")["materials"].values().associate {
        it["name"].stringValue() to
            it["consumed"].stringValue()
    }

    /**
     * Composição, 7.2: o apontamento baixa sozinho o material da reserva da OS, na etapa marcada. 30 Chalés no corte levam um
     * corte inteiro (2 PL), 40 mais o segundo (mais 2 PL); 10 Chalés montados, 5 g de cola. A caixa, item direto, não sai.
     */
    @Test fun eachReportConsumesTheInputsOfItsStepFromTheReservation() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(report(order, 0, 0, 30))
        assertEquals(listOf("8", "8", "0"), balance(painted))
        ok(report(order, 0, 0, 40))
        ok(report(order, 0, 1, 10))
        assertEquals(
            listOf(listOf("6", "6", "0"), listOf("45", "45", "0"), listOf("100", "100", "0")),
            listOf(painted, glue, carton).map(::balance),
        )
        assertEquals(mapOf("Caixa" to "0", "Placa branca pintada" to "4", "Cola" to "5"), used(order))
    }

    /**
     * Composição, 7.2 (decisão 1): a OS liberada com falta baixa o que tem reservado; sem reserva nem saldo livre, o apontamento
     * é recusado com o que falta e nada sai. O que passar da reserva (a perda) sai do saldo livre.
     */
    @Test fun withoutReservationNorFreeBalanceTheReportIsRefusedWithWhatIsMissing() {
        publishVillage()
        stockOf(painted, plate, "6")
        stockOf(glue, gram, "60")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release", mapOf("withShortage" to true)))
        ok(report(order, 0, 0, 100))
        assertEquals(listOf("2", "2", "0"), balance(painted))
        val refused = report(order, 1, 0, 200)
        assertEquals(409, refused.status)
        val message = json.readTree(refused.contentAsString)["error"].stringValue()
        assertEquals("Faltam 4 ${plate.value.code} de Placa branca pintada para apontar", message)
        assertEquals(listOf("2", "2", "0"), balance(painted))
        ok(report(order, 1, 0, 98))
        assertEquals(listOf("0", "0", "0"), balance(painted))
        ok(report(order, 0, 1, 100, glue to "1"))
        assertEquals(listOf("9", "0", "9"), balance(glue))
        // Correção 1 da Fase 7: 98 Casinhas e 100 Chalés montados terminam 49 kits, e saem 49 caixas na última etapa.
        assertEquals(listOf("51", "51", "0"), balance(carton))
        assertEquals(mapOf("Caixa" to "49", "Placa branca pintada" to "6", "Cola" to "51"), used(order))
    }

    /**
     * Composição, 7.3: o ajuste é opcional e tem sinal. A sobra (negativa) desconta do automático do apontamento e a perda
     * (positiva) sai a mais; a OS mostra o automático e o ajuste em separado (7.4).
     */
    @Test fun theOperatorAdjustsTheAutomaticUseWithALeftoverOrALoss() {
        publishVillage()
        stockOf(painted, plate, "10")
        stockOf(glue, gram, "50")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release"))
        ok(report(order, 0, 0, 33))
        ok(report(order, 0, 1, 10, glue to "-1"))
        assertEquals(listOf("46", "46", "0"), balance(glue))
        ok(report(order, 0, 1, 10, glue to "0.5"))
        assertEquals(listOf("40.5", "40.5", "0"), balance(glue))
        assertEquals(409, report(order, 0, 1, 2, glue to "-1.01").status)
        assertEquals(mapOf("Caixa" to "0", "Placa branca pintada" to "2", "Cola" to "9.5"), used(order))
        val adjustments = read("$order/execution")["reports"].values().mapNotNull { it["consumption"]?.get("quantity")?.stringValue() }
        assertEquals(listOf("-1", "0.5"), adjustments.sorted())
        // Composição, 7.4: a OS mostra a baixa automática e os ajustes em separado.
        val glueUse = read("$order/execution")["materials"].values().single { it["name"].stringValue() == "Cola" }
        assertEquals(listOf("10", "-0.5", "9.5"), listOf("automatic", "adjusted", "consumed").map { glueUse[it].stringValue() })
    }

    /**
     * Correção 1 da Fase 7: a perda soma à falta da OS. 100 Vilas com 6 de 10 PL: faltam 4. O corte dos 100 Chalés baixa 4 PL e
     * a perda de 2 PL na montagem leva as 2 que restavam: faltam 6. A chegada de 6 PL cobre a falta e o aviso some.
     */
    @Test fun theLossAddsToTheShortageAndTheArrivalCoversIt() {
        publishVillage()
        stockOf(painted, plate, "6")
        stockOf(glue, gram, "60")
        stockOf(carton, box, "100")
        val order = create(100)
        ok(put("$order/release", mapOf("withShortage" to true)))
        fun shortage() = read(order)["shortages"]?.values()?.map { it["quantity"].stringValue() }
        assertEquals(listOf("4"), shortage())
        ok(report(order, 0, 0, 100))
        ok(report(order, 0, 1, 1, painted to "2"))
        assertEquals(listOf("6"), shortage())
        // Revisão final do PR #44: a liberação repetida responde a mesma falta da consulta, com a perda.
        assertEquals(listOf("6"), ok(put("$order/release"))["shortages"]?.values()?.map { it["quantity"].stringValue() })
        ok(put("$units/stock/materials/${painted.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to plate.id, "quantity" to "6")))
        assertEquals(null, shortage())
        assertEquals(listOf("6", "6", "0"), balance(painted))
    }

    private fun JsonNode.texts(vararg fields: String) = fields.map { this[it]?.takeUnless(JsonNode::isNull)?.asString() }

    /**
     * Composição, 7.1: a OS copia de cada peça os insumos com a etapa "Consumido em": a placa no corte, pelas peças por placa
     * e as 2 placas de cada corte; a cola na montagem, por peça. A caixa, item direto, não é insumo de peça.
     */
    @Test fun theOrderCopiesTheInputsOfEachPartWithTheirStep() {
        publishVillage()
        val pieces = read(create(100))["pieces"]
        val fields = arrayOf("materialId", "step", "perPiece", "piecesPerPlate", "platesPerCut")
        assertEquals(
            listOf(
                listOf(
                    listOf(painted.id.toString(), "Corte Laser", null, "33", "2"),
                    listOf(glue.id.toString(), "Montagem", "0.5", null, null),
                ),
                listOf(listOf(painted.id.toString(), "Corte Laser", null, "49", "2")),
            ),
            pieces.values().map { piece -> piece["inputs"].values().map { it.texts(*fields) } },
        )
    }
}
