package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.BundleLine
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.shared.kernel.Text
import erp.stock.application.BundleAccounts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Kit de produtos (ADR 0028), a OS de kit inteira: o Kit Ninja leva 1 Bandana, 2 Shurikens e a caixa, embalados na etapa
 * Embalagem. A separação tira os produtos do disponível de acabados; a conferência os tira do físico e põe o kit no estoque
 * dele; a perda na Embalagem, a recontagem para menos e o encerramento devolvem o que o kit não usou.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BundleOrderFlowTest @Autowired constructor(
    val mvc: MockMvc,
    val json: ObjectMapper,
    val catalog: CatalogService,
    val bundles: BundleAccounts,
) {
    private val group = GroupId("mundo-eduk")
    private val admin = jwt().jwt { it.subject("00000000-0000-4000-8000-000000000002").issuer(System.getenv("OIDC_ISSUER")) }
    private val units = "/api/units/eduk"
    private val orders = "$units/production-orders"
    private val code = UUID.randomUUID().toString().take(8)

    private fun send(path: String, body: Any? = null, status: Int = 200, post: Boolean = false): JsonNode {
        val response = (if (post) mvc.post(path) { body(this, body) } else mvc.put(path) { body(this, body) }).andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsString.ifEmpty { "null" })
    }

    private fun body(request: MockHttpServletRequestDsl, body: Any?) {
        request.with(admin)
        if (body != null) {
            request.contentType = MediaType.APPLICATION_JSON
            request.content = json.writeValueAsString(body)
        }
    }

    private fun read(path: String): JsonNode {
        val response = mvc.get(path) { with(admin) }.andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsString)
    }

    private fun refused(path: String, message: String, body: Any? = null) =
        assertEquals(Text.sentence(message), send(path, body, 409)["error"].stringValue())

    private fun item(kind: Kind, name: String, unit: Item? = null, bundle: Boolean? = null): Item {
        val family = unit?.let { catalog.save(group, Kind.CATEGORY, ItemInput("F-$name-$code", "Família $name"), null) }
        val input = ItemInput("$name-$code", name, if (unit == null) "contagem" else "", categoryId = family?.id, unitId = unit?.id)
        return catalog.save(group, kind, input.copy(isBundle = bundle), null)
    }

    // Os cadastros nascem dentro da transação de cada teste (`by lazy`), e o rollback os leva embora.
    private val box by lazy { item(Kind.UNIT, "CX") }
    private val carton by lazy { item(Kind.MATERIAL, "Caixa", box) }
    private val bandana by lazy { item(Kind.PRODUCT, "Bandana") }
    private val shuriken by lazy { item(Kind.PRODUCT, "Shuriken") }
    private val ninja by lazy { item(Kind.PRODUCT, "Kit Ninja", bundle = true) }

    /** Bandana com 40 e Shuriken com 100 no inventário inicial, 50 caixas e o Kit Ninja publicado. */
    private fun factory() {
        send("$units/sales/products/${bandana.id}/opening/${UUID.randomUUID()}", mapOf("quantity" to 40))
        send("$units/sales/products/${shuriken.id}/opening/${UUID.randomUUID()}", mapOf("quantity" to 100))
        send("$units/stock/materials/${carton.id}/opening/${UUID.randomUUID()}", mapOf("unitId" to box.id, "quantity" to "50"))
        val star = item(Kind.PART, "Estrela")
        val loose = Sheet(listOf(PieceLine(star.id, 1, listOf(RouteStep("Corte", "corte")))), emptyList())
        listOf(bandana, shuriken).forEach { publish(it, loose) }
        val sheet = Sheet(
            emptyList(),
            listOf(MaterialLine(carton.id, box.id, "1".toBigDecimal())),
            productSteps = listOf(RouteStep("Embalagem", "montagem")),
            bundleLines = listOf(BundleLine(bandana.id, 1), BundleLine(shuriken.id, 2)),
        )
        publish(ninja, sheet)
    }

    private fun publish(product: Item, sheet: Sheet) {
        val draft = send("$units/products/${product.id}/drafts", sheet, post = true)["id"].stringValue()
        send("$units/products/${product.id}/drafts/$draft/publication", mapOf("revision" to 1), post = true)
    }

    private fun released(kits: Int): UUID = UUID.randomUUID().also {
        send("$orders/$it", mapOf("productId" to ninja.id, "version" to 1, "quantity" to kits))
        send("$orders/$it/release")
    }

    private fun separation(order: UUID, key: UUID = UUID.randomUUID()) = "$units/planning/orders/$order/separations/$key"

    private fun separate(order: UUID, kits: Int, key: UUID = UUID.randomUUID()) = send(separation(order, key), mapOf("quantity" to kits))

    private fun pack(order: UUID, done: Int, lost: Int = 0, key: UUID = UUID.randomUUID()) = send(
        "$orders/$order/reports/$key",
        mapOf("pieceIndex" to 0, "stepIndex" to 0, "quantity" to done, "lost" to lost, TOOK),
    )

    private fun receive(order: UUID, kits: Int, key: UUID = UUID.randomUUID()) =
        send("$orders/$order/finished-receipts/$key", mapOf("quantity" to kits))

    /** O saldo de acabados do [product]: físico, disponível, separado para kits e usado em kits. */
    private fun finished(product: Item): List<Long> = read("$units/sales/products").values()
        .single { it["productId"].stringValue() == product.id.toString() }["balance"]
        .let { balance -> listOf("physical", "available", "bundleSeparated", "bundleUsed").map { balance[it]?.longValue() ?: 0 } }

    private fun cartons() = read("$units/stock/materials/${carton.id}")["physical"].stringValue().toBigDecimal().toInt()

    /** A Embalagem da OS no Kanban: disponíveis e, deles, os do estoque (a separação). */
    private fun packing(order: UUID): List<String> = read("$orders/$order/execution")["pieces"].values().single()["steps"][0]
        .let { step -> listOf(step["available"].stringValue(), step["fromStock"].stringValue()) }

    private fun capacity() = read("$units/planning/products/${ninja.id}/versions/1/capacity")["kits"].longValue()

    /** Auditoria de UI, item 90: antes de criar a OS, a prévia diz os produtos prontos que o lote leva, além da caixa. */
    @Test fun thePreviewOfABundleShowsItsProducts() {
        factory()
        val preview = "$orders/materials?productId=${ninja.id}&version=1&quantity=45"
        val rows = read(preview).values().map { row ->
            listOf("name", "unitCode", "required", "available", "shortage").map { row[it].stringValue() }
        }
        assertEquals(
            listOf(listOf("Bandana", "", "45", "40", "5"), listOf("Shuriken", "", "90", "100", "0")),
            rows.take(2),
        )
        assertEquals(listOf("Caixa", "CX-$code"), rows.last().take(2))
        separate(released(30), 25)
        assertEquals("15", read(preview).values().first()["available"].stringValue())
    }

    @Test fun aBundleSeparationTakesTheProductsOutOfTheAvailable() {
        factory()
        val order = released(30)
        assertEquals(listOf("0", "0"), packing(order))
        assertEquals(40L, capacity())
        assertTrue(read("$units/planning/products/${ninja.id}/versions/1/capacity")["bundle"].booleanValue())
        val key = UUID.randomUUID()
        separate(order, 25, key)
        assertEquals(listOf(40L, 15L, 25L, 0L), finished(bandana))
        assertEquals(listOf(100L, 50L, 50L, 0L), finished(shuriken))
        assertEquals(listOf("25", "25"), packing(order))
        assertEquals(15L, capacity())
        refused(separation(order), "Confira o saldo a separar da OS", mapOf("quantity" to 6))
        refused(separation(released(20)), "Saldo livre insuficiente para Bandana", mapOf("quantity" to 20))
        send("${separation(order, key)}/cancellation")
        assertEquals(listOf(40L, 40L, 0L, 0L), finished(bandana))
        assertEquals(listOf("0", "0"), packing(order))
    }

    @Test fun aCheckedBundleLeavesTheProductsAndEntersItsOwnStock() {
        factory()
        val order = released(30)
        separate(order, 20)
        pack(order, 10)
        assertEquals(40, cartons())
        receive(order, 10)
        assertEquals(listOf(10L, 10L, 0L, 0L), finished(ninja))
        assertEquals(listOf(30L, 20L, 10L, 10L), finished(bandana))
        assertEquals(listOf(80L, 60L, 20L, 20L), finished(shuriken))
        assertEquals(40, cartons())
        mvc.patch("$units/costs/channels/whatsapp") { body(this, mapOf("active" to true)) }.andExpect { status { isOk() } }
        val sale = UUID.randomUUID()
        send(
            "$units/sales/$sale",
            mapOf(
                "date" to "2026-12-21",
                "productId" to ninja.id,
                "quantity" to 3,
                "unitPrice" to "50",
                "channel" to "WhatsApp",
                "channelId" to "whatsapp",
            ),
        )
        assertEquals(listOf(10L, 7L, 0L, 0L), finished(ninja))
        send("$units/sales/$sale/dispatches/${UUID.randomUUID()}", mapOf("date" to "2026-12-21", "quantity" to 3))
        assertEquals(listOf(7L, 7L, 0L, 0L), finished(ninja))
        assertEquals(listOf(30L, 20L, 10L, 10L), finished(bandana))
    }

    /**
     * Decisão 6 (21/12): a unidade perdida na Embalagem devolve os produtos dela ao disponível; a caixa segue a baixa de hoje e
     * só sai pelas embaladas. O encerramento devolve o que a separação ainda segurava.
     */
    @Test fun aBundleLostInThePackingGivesItsProductsBackAndTheClosureTheRest() {
        factory()
        val order = released(30)
        separate(order, 20)
        pack(order, 8, lost = 2)
        assertEquals(listOf(40L, 22L, 18L, 0L), finished(bandana))
        assertEquals(42, cartons())
        receive(order, 8)
        assertEquals(listOf(32L, 22L, 10L, 8L), finished(bandana))
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        assertEquals(listOf(32L, 32L, 0L, 8L), finished(bandana))
        assertEquals(listOf(84L, 84L, 0L, 16L), finished(shuriken))
        assertEquals(42, cartons())
    }

    @Test fun aRecountDownReturnsTheProductsToTheSeparation() {
        factory()
        val order = released(10)
        separate(order, 10)
        pack(order, 10)
        val receipt = UUID.randomUUID()
        receive(order, 10, receipt)
        assertEquals(listOf(30L, 30L, 0L, 10L), finished(bandana))
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 7, "reason" to "Contei de novo")
        assertEquals("applied", send("$orders/$order/corrections/${UUID.randomUUID()}", recount)["state"].stringValue())
        assertEquals(listOf(7L, 7L, 0L, 0L), finished(ninja))
        assertEquals(listOf(33L, 30L, 3L, 7L), finished(bandana))
        receive(order, 3)
        assertEquals(listOf(10L, 10L, 0L, 0L), finished(ninja))
        assertEquals(listOf(30L, 30L, 0L, 10L), finished(bandana))
    }

    /**
     * A1 (21/12/2026): a recontagem de 10 para 7 deixa 3 unidades do kit separadas sem conferência depois da Embalagem, e o
     * encerramento as espera. A perda delas na conferência devolve os produtos ao disponível de acabados (por kit × perdidas),
     * sem baixar a caixa de novo, e a OS encerra.
     */
    @Test fun aBundleLostAfterThePackingGivesItsProductsBackAndLetsTheOrderClose() {
        factory()
        val order = released(10)
        separate(order, 10)
        pack(order, 10)
        val receipt = UUID.randomUUID()
        receive(order, 10, receipt)
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 7, "reason" to "Contei de novo")
        assertEquals("applied", send("$orders/$order/corrections/${UUID.randomUUID()}", recount)["state"].stringValue())
        assertEquals(listOf(33L, 30L, 3L, 7L), finished(bandana))
        assertEquals(listOf(86L, 80L, 6L, 14L), finished(shuriken))
        val closure = "$orders/$order/closure"
        val reason = mapOf("reason" to "Lote encerrado")
        refused(closure, "Há 3 unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda", reason)
        val totals = send("$orders/$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 0, "lost" to 3))
        assertEquals(listOf(0L, 3L), listOf(totals["checkable"].longValue(), totals["finishedLost"].longValue()))
        assertEquals(listOf(33L, 33L, 0L, 7L), finished(bandana))
        assertEquals(listOf(86L, 86L, 0L, 14L), finished(shuriken))
        assertEquals(listOf(7L, 7L, 0L, 0L), finished(ninja))
        assertEquals(40, cartons())
        send(closure, reason)
        assertEquals(listOf(33L, 33L, 0L, 7L), finished(bandana))
    }

    /** O estorno do apontamento com perda devolve os produtos dela à separação, e saem de novo do disponível. */
    @Test fun aReversedLossTakesTheProductsBackToTheSeparation() {
        factory()
        val order = released(30)
        separate(order, 20)
        val report = UUID.randomUUID()
        pack(order, 8, lost = 2, key = report)
        assertEquals(listOf(40L, 22L, 18L, 0L), finished(bandana))
        send("$orders/$order/report-reversals/${UUID.randomUUID()}", mapOf("reportId" to report))
        assertEquals(listOf(40L, 20L, 20L, 0L), finished(bandana))
        assertEquals(50, cartons())
    }

    /** O terceiro recebe os kits separados que esperam na etapa dele, e não mais que eles. */
    @Test fun aBundleOrderSendsItsSeparatedKitsToAPartner() {
        factory()
        val order = released(5)
        separate(order, 5)
        val lot = mapOf("orderId" to order, "contractUnit" to "kit", "stepIndex" to 0, "quantity" to 3)
        val body = lot + mapOf("partner" to "Montagem externa", "unitPrice" to "2", "date" to "2026-12-21")
        send("$units/outsourcing/${UUID.randomUUID()}", body)
        assertEquals(listOf("2", "2"), packing(order))
        refused(
            "$units/outsourcing/${UUID.randomUUID()}",
            "Quantidade acima do que espera na etapa Embalagem desta OS: até 2 produtos",
            body,
        )
    }

    /** Cada conta de kit tem o seu teto no `update`: o movimento que passa dele é recusado e não grava nada. */
    @Test fun eachBundleAccountRefusesWhatPassesItsCeiling() {
        factory()
        val plant = PlantId("eduk")
        assertFalse(bundles.separate(plant, bandana.id, 41))
        assertTrue(bundles.separate(plant, bandana.id, 40))
        assertFalse(bundles.use(plant, bandana.id, 1))
        assertFalse(bundles.release(plant, bandana.id, 41))
        assertTrue(bundles.release(plant, bandana.id, 40))
        assertFalse(bundles.restore(plant, bandana.id, 1))
        assertEquals(listOf(40L, 40L, 0L, 0L), finished(bandana))
    }

    /** O ajuste do produto (ADR 0055) aceita menos do que os kits separaram: o disponível fica negativo, e nada mais sai dele. */
    @Test fun aProductAdjustedBelowWhatTheBundlesHoldStaysNegative() {
        factory()
        separate(released(30), 25)
        val physical = finished(bandana).first()
        val body = mapOf("current" to physical, "target" to 20)
        send("$units/stock/products/${bandana.id}/adjustments/${UUID.randomUUID()}", body, 204)
        assertEquals(listOf(20L, -5L, 25L, 0L), finished(bandana))
        assertFalse(bundles.separate(PlantId("eduk"), bandana.id, 1))
    }

    /** Com a OS encerrada, a recontagem para menos devolve os produtos ao disponível, e não a uma separação que já acabou. */
    @Test fun aRecountDownAfterTheClosureGivesTheProductsBackToTheAvailable() {
        factory()
        val order = released(20)
        separate(order, 10)
        pack(order, 10)
        val receipt = UUID.randomUUID()
        receive(order, 10, receipt)
        send("$orders/$order/closure", mapOf("reason" to "Lote encerrado"))
        val recount = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 7, "reason" to "Contei de novo")
        assertEquals("applied", send("$orders/$order/corrections/${UUID.randomUUID()}", recount)["state"].stringValue())
        assertEquals(listOf(7L, 7L, 0L, 0L), finished(ninja))
        assertEquals(listOf(33L, 33L, 0L, 7L), finished(bandana))
    }
}
