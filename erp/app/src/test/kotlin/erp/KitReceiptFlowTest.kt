package erp

import erp.engineering.domain.Kind
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.*
import java.time.Instant
import java.util.UUID

/** A conferência das unidades da OS e a recontagem dela. */
@SpringBootTest
@AutoConfigureMockMvc
class KitReceiptFlowTest : OrderScenario() {
    @Test fun checkingThirtyVillageKitsReceivesThemOnceAndKeepsOrderOpen() {
        val village = item(Kind.PRODUCT, "Vila Natalina")
        val draft = sheets.create(GroupId(group), village, Sheet(listOf(PieceLine(wheel, 1, listOf(RouteStep("Montagem")))), emptyList()))
        sheets.publishIn(db, plant, GroupId(group), village, draft, draft.revision, Actor("teste", "Engenharia"))
        val order = "$base/${UUID.randomUUID()}"
        put(order, mapOf("productId" to village, "version" to 1, "quantity" to 150))
        val receipts = "$order/finished-receipts"
        val first = "$receipts/${UUID.randomUUID()}"
        val thirty = mapOf("quantity" to 30)
        put(first, thirty, 409)
        put("$order/release")
        finishRouting("$order")
        val result = put(first, thirty)
        assertEquals(30, result["received"].intValue())
        assertEquals(120, result["remaining"].intValue())
        assertEquals(30, result["stock"].intValue())
        assertEquals(result, put(first, thirty))
        put(first, mapOf("quantity" to 31), 409)
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 121), 409)
        assertEquals(result, get(receipts))
        assertEquals("released", get(order)["status"].stringValue())
        assertEquals(150, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 120))["stock"].intValue())
    }

    /** Caracterização (0.6): a OS de kits não aceita conferência de zero kits. */
    @Test fun kitReceiptNeedsAtLeastOneKit() {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command(kits = 10))
        put("$order/release")
        assertEquals(
            "Informe um número inteiro a partir de 1.",
            put("$order/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 0), 400)["error"].stringValue(),
        )
    }

    @Test fun repeatedRecountsUseTheEffectiveRevisionAndPreserveHistory() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command(kits = 150))
        put("$order/closure", mapOf("reason" to "Antes da liberação"), 409)
        put("$order/release")
        finishRouting("$order")
        val receipt = UUID.randomUUID()
        put("$order/finished-receipts/$receipt", mapOf("quantity" to 30))
        put(
            "/api/units/$plant/sales/${UUID.randomUUID()}",
            mapOf(
                "date" to "2026-11-27",
                "productId" to product,
                "quantity" to 10,
                "unitPrice" to "2.50",
                "channel" to "Site",
                "channelId" to channel,
            ),
        )
        val body = mapOf("receiptId" to receipt, "revision" to 0, "counted" to 28, "reason" to "Recontagem")
        val key = "$order/corrections/${UUID.randomUUID()}"
        val adjusted = put(key, body)
        assertEquals("applied", adjusted["state"].stringValue())
        assertEquals(adjusted, put(key, body))
        for (change in listOf(
            mapOf("counted" to 29),
            mapOf("reason" to "Outro"),
            mapOf("revision" to 1),
            mapOf("receiptId" to UUID.randomUUID()),
        )) {
            put(key, body + change, 409)
        }
        val totals = get("$order/finished-receipts")
        assertEquals(18, totals["stock"].intValue())
        assertEquals(122, totals["remaining"].intValue())
        val line = get("$order/receipt-lines").single()
        assertEquals(28, line["effective"].intValue())
        // A correção mostra quando e quem conferiu os kits (defeito do manual: "31/12/1969" e sem a pessoa).
        assertFalse(line["receivedAt"].isNull)
        assertFalse(line["actor"].isNull)
        // O instante da correção vai em ISO com fuso, para a tela mostrar no fuso da fábrica, e não o texto cru do banco.
        java.time.Instant.parse(adjusted["createdAt"].stringValue())
        assertEquals(adjusted, get("$base/corrections")["items"].single())
        // P5.1: filtros de OS e de estado no servidor, e o cursor da página seguinte.
        assertEquals(adjusted, get("$base/corrections?order=$id&state=applied")["items"].single())
        assertTrue(get("$base/corrections?order=${UUID.randomUUID()}")["items"].isEmpty)
        assertTrue(get("$base/corrections?state=pending")["items"].isEmpty)
        assertTrue(get("$base/corrections?after=2000-01-01T00:00~${UUID.randomUUID()}")["items"].isEmpty)
        assertEquals(adjusted, get("$base/corrections?after=2999-01-01T00:00~${UUID.randomUUID()}")["items"].single())
        get("$base/corrections?state=other", 400)
        get("$base/corrections?after=x", 400)
        val newKey = "$order/corrections/${UUID.randomUUID()}"
        put(newKey, body, 409)
        put(newKey, body + mapOf("revision" to 1, "counted" to 28), 409)
        put(newKey, body + mapOf("revision" to 1, "counted" to 151), 409)
        put(newKey, body + mapOf("receiptId" to UUID.randomUUID()), 404)
        put(newKey, body + mapOf("revision" to 1, "counted" to 10))
        assertEquals(0, get("$order/finished-receipts")["stock"].intValue())
        put("$key/resolution", mapOf("reason" to "Inexistente"), 409)
        put("$order/corrections/${UUID.randomUUID()}/resolution", mapOf("reason" to "Inexistente"), 404)
        put("$order/closure", mapOf("reason" to ""), 400)
        put("$order/closure", mapOf("reason" to "Fim do lote"))
        put("$order/closure", mapOf("reason" to "Outro"), 409)
    }
}
