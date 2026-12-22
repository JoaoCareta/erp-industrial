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
import org.junit.jupiter.api.Assertions.assertTrue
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
 * Composição, Fase 5: o aviso de falta na OS, com a Vila Natalina 2 do plano na fábrica eduk semeada. Cadastros, fichas, saldo
 * e OS nascem dentro da transação do teste, e o rollback os leva embora.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class OrderShortageFlowTest @Autowired constructor(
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
    private val painted by lazy { item(Kind.MATERIAL, "Placa branca pintada", plate) }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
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

    private fun publishPart(part: Item, perPlate: Int) {
        val draft = parts.create(group, part.id, cutPart(painted, perPlate))
        parts.publish(group, part.id, draft.id, draft.revision, Actor("teste", "Engenharia"), PlantId("eduk"))
    }

    /** A Vila Natalina 2 do plano, publicada pelas fichas das peças: 1 Chalé (33 por placa), 2 Casinhas (49) e a caixa. */
    private fun publishVillage(): Int {
        publishPart(chalet, 33)
        publishPart(house, 49)
        val kit = mapOf(
            "pieces" to listOf(mapOf("partId" to chalet.id, "quantity" to 1), mapOf("partId" to house.id, "quantity" to 2)),
            "materials" to listOf(mapOf("materialId" to carton.id, "unitId" to box.id, "quantity" to 1)),
        )
        val draft = ok(post("$units/products/${product.id}/drafts", kit))["id"].stringValue()
        return ok(post("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1))).intValue()
    }

    private fun stockOf(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun create(kits: Int, version: Int = 1): String {
        val id = UUID.randomUUID()
        ok(put("$orders/$id", mapOf("productId" to product.id, "version" to version, "quantity" to kits)))
        return "$orders/$id"
    }

    private fun JsonNode.rows(vararg fields: String) = values().map { row -> fields.map { row[it].stringValue() } }

    /**
     * Composição, 5.3 (decisão 2): a OS de 100 Vilas reserva a placa pelo corte inteiro, 10 placas (Chalé 2 cortes = 4, Casinha
     * 3 cortes = 6), e não 7,11; a caixa, que não é placa do corte, segue a fração. O "Por kit" continua a fração da ficha.
     */
    @Test fun theOrderNeedsTheCuttingPlateByWholeCut() {
        publishVillage()
        val order = read(create(100))
        assertEquals(
            listOf(listOf("Caixa", "1", "100"), listOf("Placa branca pintada", "0.071119", "10")),
            order["materials"].rows("name", "perKit", "required"),
        )
    }

    /**
     * Composição, 5.4: com 6 PL livres, a OS de 100 Vilas mostra Necessário 10, Disponível 6 e Falta 4 da placa pintada; a
     * caixa sem conta na fábrica falta inteira. A mesma conta vale antes de criar a OS, pela versão e pelo lote escolhidos.
     */
    @Test fun theOrderShowsWhatIsRequiredAvailableAndMissing() {
        publishVillage()
        stockOf(painted, plate, "6")
        val expected = listOf(listOf("Caixa", "100", "0", "100"), listOf("Placa branca pintada", "10", "6", "4"))
        val fields = arrayOf("name", "required", "available", "shortage")
        assertEquals(expected, read("${create(100)}/materials").rows(*fields))
        assertEquals(expected, read("$orders/materials?productId=${product.id}&version=1&quantity=100").rows(*fields))
        val refused = mvc.get("$orders/materials?productId=${product.id}&version=1&quantity=0") { with(admin) }.andReturn().response
        val error = json.readTree(refused.contentAsString)["error"].stringValue()
        assertEquals(400 to "Informe de 1 a 1000000 unidades na OS.", refused.status to error)
    }

    private fun stock(material: Item) = read("$units/stock/materials/${material.id}")

    /**
     * Composição, 5.5a (decisão 1): a liberação continua recusando, com o que falta de cada material na mensagem. "Liberar
     * mesmo assim" repete a liberação na mesma rota e reserva o disponível de cada material (6 PL), e a OS grava e mostra a
     * falta (4 PL de placa pintada e as 100 caixas, que nunca tiveram conta). Repetir devolve a mesma OS; encerrar devolve a
     * reserva e tira o aviso.
     */
    @Test fun releasingAnywayReservesWhatIsFreeAndShowsTheShortage() {
        publishVillage()
        stockOf(painted, plate, "6")
        val path = create(100)
        val refused = put("$path/release")
        assertEquals(409, refused.status)
        val message = json.readTree(refused.contentAsString)["error"].stringValue()
        val (pl, cx) = plate.value.code to box.value.code
        assertTrue("4 $pl de Placa branca pintada" in message && "100 $cx de Caixa" in message && message.startsWith("Faltam "), message)
        assertEquals("draft", read(path)["status"].stringValue())
        val released = ok(put("$path/release", mapOf("withShortage" to true)))
        val missing = listOf(listOf("Caixa", cx, "100"), listOf("Placa branca pintada", pl, "4"))
        assertEquals("released" to missing, released["status"].stringValue() to released["shortages"].rows("name", "unitCode", "quantity"))
        assertEquals(listOf("6", "6", "0"), listOf("physical", "reserved", "available").map { stock(painted)[it].stringValue() })
        assertEquals(released, ok(put("$path/release", mapOf("withShortage" to true))))
        assertEquals(released, ok(put("$path/release")))
        assertEquals(released, read(path))
        val closed = ok(put("$path/closure", mapOf("reason" to "Falta de placa")))
        assertEquals("closed" to null, closed["status"].stringValue() to closed["shortages"])
        assertEquals("0", stock(painted)["reserved"].stringValue())
    }

    /**
     * Auditoria de UI, 22/12: a OS liberada com falta e encerrada com perda mostra a reserva inicial que o Estoque guardou, as
     * 6 PL. As 50 PL perdidas saem do estoque no encerramento, sem virar reserva.
     */
    @Test fun theLossAtTheClosureIsNotTheInitialReserve() {
        publishVillage()
        stockOf(painted, plate, "6")
        val order = releasedWithShortage(100)
        fun initial() = read("$order/execution")["materials"].rows("name", "initial")
        val reserved = listOf(listOf("Caixa", "0"), listOf("Placa branca pintada", "6"))
        assertEquals(reserved, initial())
        val lost = listOf(mapOf("materialId" to painted.id, "quantity" to "50"))
        ok(put("$order/closure", mapOf("reason" to "Placas estragadas", "materials" to lost)))
        assertEquals("-44", stock(painted)["physical"].stringValue())
        assertEquals(reserved, initial())
    }

    private fun receive(material: Item, unit: Item, quantity: String) = ok(
        put("$units/stock/materials/${material.id}/receipts/${UUID.randomUUID()}", mapOf("unitId" to unit.id, "quantity" to quantity)),
    )

    private fun releasedWithShortage(kits: Int) = create(kits).also { ok(put("$it/release", mapOf("withShortage" to true))) }

    private fun missing(path: String) = read(path)["shortages"]?.rows("name", "quantity").orEmpty()

    /**
     * Composição, 5.7 (decisão do cliente, 08/12): quando o material chega, a OS liberada com falta reserva sozinha o que faltava,
     * a mais antiga primeiro e nunca além do que entrou, e o aviso some quando a falta de todos os materiais zera. A reserva que
     * volta ao livre no encerramento de uma OS também cobre as outras.
     */
    @Test fun theOrderReleasedWithShortageReservesWhatArrivesOldestFirst() {
        publishVillage()
        stockOf(painted, plate, "6")
        val oldest = releasedWithShortage(100)
        val newest = releasedWithShortage(100)
        assertEquals(listOf(listOf("Caixa", "100"), listOf("Placa branca pintada", "10")), missing(newest))
        receive(painted, plate, "7")
        assertEquals(listOf(listOf("Caixa", "100")), missing(oldest))
        assertEquals(listOf(listOf("Caixa", "100"), listOf("Placa branca pintada", "7")), missing(newest))
        assertEquals(listOf("13", "13", "0"), listOf("physical", "reserved", "available").map { stock(painted)[it].stringValue() })
        stockOf(carton, box, "150")
        assertEquals("released" to null, read(oldest).let { it["status"].stringValue() to it["shortages"] })
        val left = listOf(listOf("Caixa", "50"), listOf("Placa branca pintada", "7"))
        assertEquals(left, missing(newest))
        assertEquals(left, ok(put("$newest/release"))["shortages"].rows("name", "quantity"))
        ok(put("$oldest/closure", mapOf("reason" to "Cancelada")))
        assertEquals(listOf<List<String>>(), missing(newest))
        assertEquals(listOf("13", "10", "3"), listOf("physical", "reserved", "available").map { stock(painted)[it].stringValue() })
    }
}
