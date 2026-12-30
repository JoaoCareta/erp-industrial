package erp

import erp.engineering.domain.Kind
import erp.harness.Races
import erp.sales.application.SaleAdjusted
import erp.sales.application.SaleCancelled
import erp.sales.application.SaleConfirmed
import erp.sales.application.SaleDispatched
import erp.sales.application.SaleReturned
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import erp.stock.api.FinishedStock
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Vendas: a reserva dos acabados, a negociação do canal e a expedição. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class SaleFlowTest @Autowired constructor(
    val finished: FinishedStock,
    val transactions: TransactionTemplate,
) : OrderScenario() {
    @Test fun saleReducesOnlyFinishedStockAndReplayIsSafe(events: ApplicationEvents) {
        publish()
        val order = "$base/${UUID.randomUUID()}"
        put(order, command())
        put("$order/release")
        finishRouting("$order")
        val receipts = "$order/finished-receipts"
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val url = "/api/units/$plant/sales/${UUID.randomUUID()}"
        val sale = mapOf(
            "productId" to product,
            "quantity" to 10,
            "unitPrice" to "12.50",
            "channel" to "Loja física",
            "channelId" to channel,
            "date" to "2026-11-27",
        )
        assertEquals("125.00", put(url, sale)["total"].stringValue())
        put(url, sale)
        put(url, sale + ("quantity" to 9), 409)
        put("/api/units/$plant/sales/${UUID.randomUUID()}", sale + ("quantity" to 21), 409)
        assertEquals(20, get(receipts)["stock"].intValue())
        assertEquals(30, get(receipts)["received"].intValue())
        assertEquals(90, put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 70))["stock"].intValue())
        assertEquals(1, get("/api/units/$plant/sales")["items"].size())
        assertEquals(listOf(10), events.stream(SaleConfirmed::class.java).map { it.quantity }.toList())
    }

    /** Caracterização (0.6): venda e expedição de kits respeitam o saldo de acabados e a recontagem retida. */
    @Test fun finishedStockRefusesSalesAndDispatchesBeyondTheBalance() {
        pendingRecount()
        val sales = "/api/units/$plant/sales"
        val sale = saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 1, "unitPrice" to "10", "channel" to "Loja")
        assertEquals("Saldo de acabados insuficiente.", put("$sales/${UUID.randomUUID()}", sale, 409)["error"].stringValue())
        val committed = get(sales)["items"].single()["id"].stringValue()
        assertEquals(
            "Saldo físico comprometido pela recontagem.",
            put("$sales/$committed/dispatches/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 29), 409)["error"]
                .stringValue(),
        )
    }

    /** Volta ao 10/10, 3.7: a lista de vendas lê o saldo de todos os produtos numa consulta; quem nunca teve kit mostra zero. */
    @Test fun salesListEveryProductBalanceInOneRead() {
        val products = (1..3).map { item(Kind.PRODUCT, "Kit $it") }
        products.take(2).forEachIndexed { index, id ->
            put("/api/units/$plant/sales/products/$id/opening/${UUID.randomUUID()}", mapOf("quantity" to index + 4))
        }
        val listed = get("/api/units/$plant/sales/products").associate {
            it["productId"].stringValue() to
                it["balance"]["available"].intValue()
        }
        assertEquals(listOf(4, 5, 0), products.map { listed[it.toString()] })
    }

    /** Volta ao 10/10, 2.3: as baixas de acabados têm teto no banco; sem saldo, recusam (409) em vez de estourar o CHECK. */
    @Test fun finishedDebitsBeyondTheBalanceAreConflictsThatChangeNothing() {
        put("/api/units/$plant/sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val factory = PlantId(plant)
        val cancel = assertThrows<DomainError.Conflict> { transactions.execute { finished.cancelSale(factory, product, 1) } }
        assertEquals("A reserva de unidades é menor que a venda cancelada", cancel.message)
        val inspect = assertThrows<DomainError.Conflict> { transactions.execute { finished.inspectReturn(factory, product, 1) } }
        assertEquals("A devolução passa das unidades vendidas", inspect.message)
        val reverse = assertThrows<DomainError.Conflict> { transactions.execute { finished.reverseInspection(factory, product, 1) } }
        assertEquals("As unidades aproveitáveis da inspeção já saíram do disponível de acabados", reverse.message)
        assertEquals(
            listOf(0L, 0L, 0L),
            db.queryForList("select sale_reserved,sold,sale_returned from finished_stock where plant_id=? and product_id=?", plant, product)
                .single().values.map { (it as Number).toLong() },
        )
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/cancellation")
    fun competingCancellationsOfASaleReleaseItsReserveOnce() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        assertEquals(listOf(30, 10, 20), kits(sales))
        val cancellation = "$sale/cancellation" to mapOf("date" to "2026-11-23")
        assertEquals(listOf(200, 200), raced(cancellation, cancellation))
        assertEquals(listOf(30, 0, 30), kits(sales))
    }

    @Test fun validatesPartialShipmentsDatesQuantitiesAndConflictingRetries(events: ApplicationEvents) {
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val ship = "$sale/dispatches/${UUID.randomUUID()}"
        val input = mapOf("date" to "2026-11-24", "quantity" to 2)
        val credit = input + ("reason" to "Ajuste")
        val inspect = mapOf("date" to "2026-11-25", "good" to 1, "damaged" to 0, "reason" to "Inspeção")
        get("$sale/dispatches", 404)
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        val confirm = saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "1")
        put(sale, confirm)
        put("$sale/cancellation", mapOf("date" to "2026-11-22"), 409)
        put(ship, input + ("date" to "2026-11-22"), 409)
        put(ship, input + ("quantity" to 11), 409)
        put(ship, input)
        put(ship, input + ("date" to "2026-11-25"), 409)
        put("$sale/dispatches/${UUID.randomUUID()}", input + ("quantity" to 8))
        val adjustment = "$ship/adjustments/${UUID.randomUUID()}"
        val inspection = "$ship/inspections/${UUID.randomUUID()}"
        put(adjustment, credit + ("date" to "2026-11-23"), 409)
        put(adjustment, credit + ("reason" to ""), 400)
        put(adjustment, credit)
        put(adjustment, credit + ("reason" to "Outro"), 409)
        put(inspection, inspect + mapOf("good" to 0), 400)
        put(inspection, inspect + mapOf("good" to Int.MAX_VALUE, "damaged" to 1), 400)
        put(inspection, inspect)
        put(inspection, inspect + ("good" to 2), 409)
        put("$sale/dispatches/${UUID.randomUUID()}/adjustments/${UUID.randomUUID()}", credit, 404)
        val other = "$sales/${UUID.randomUUID()}"
        put(other, confirm + ("quantity" to 1))
        put("$other/cancellation", mapOf("date" to "2026-11-25"))
        put("$other/cancellation", mapOf("date" to "2026-11-26"), 409)
        get("/api/units/$plant/dashboard/management/unknown?from=2026-11-24&until=2026-11-24", 400)
        // Dia na fábrica, A1-40: cada remessa diz quando foi registrada, para separar duas do mesmo dia.
        val shipments = get("$sale/dispatches").values()
        assertEquals(listOf(2, 8), shipments.map { it["quantity"].asInt() })
        assertTrue(shipments.all { Instant.parse(it["recordedAt"].asString()) <= Instant.now() })
        // Fatos só quando grava: recusas não publicam; só a inspeção diz que o produto voltou.
        assertEquals(listOf(2, 8), events.stream(SaleDispatched::class.java).map { it.quantity }.toList())
        assertEquals(listOf(2), events.stream(SaleAdjusted::class.java).map { it.quantity }.toList())
        assertEquals(listOf(1), events.stream(SaleReturned::class.java).map { it.quantity }.toList())
        assertEquals(listOf(other.substringAfterLast('/')), events.stream(SaleCancelled::class.java).map { it.saleId.toString() }.toList())
    }

    @Test fun channelNegotiationReservesOnceAndKeepsHistoricalTermsOnRetry() {
        val sales = "/api/units/$plant/sales"
        fun configure(body: Map<String, Any>, endpoint: String = "/api/units/$plant/costs/channels/ml") {
            mvc.patch(endpoint) {
                with(admin)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }
                .andExpect { status { isOk() } }
        }
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        val path = "$sales/${UUID.randomUUID()}"
        val data = mapOf(
            "productId" to product,
            "quantity" to 1,
            "date" to "2026-11-27",
            "channel" to "Mercado Livre",
            "channelId" to "ml",
            "unitPrice" to "18",
        )
        val listing = "/api/units/$plant/costs/products/$product/channels/ml"
        put(path, data, 400)
        configure(mapOf("active" to true))
        configure(mapOf("ref" to 2000), listing)
        val saved = put(path, data + ("referencePrice" to "1.00"))
        assertEquals("ml", saved["channelId"].stringValue())
        assertEquals("20.00", saved["referencePrice"].stringValue())
        configure(mapOf("ref" to 2100), listing)
        configure(mapOf("name" to "Outro nome", "active" to false))
        assertEquals(saved, put(path, data))
        put(path, data + ("channelId" to "shopee"), 409)
        put("$sales/${UUID.randomUUID()}", data, 400)
        val read = get(sales)["items"].single()
        assertEquals(saved, read.unsigned())
        // P5.1: busca no servidor por canal, data (dois formatos) e nome do produto; venda aberta por link pelo id.
        val name = get("$sales/products").single()["name"].stringValue()
        // Terceiro dia, T1-08: o canal não diferencia acento, como o produto ("mércado" acha "Mercado Livre").
        for (found in listOf("mercado", "mércado", "2026-11", "27/11/2026", name.takeLast(4).uppercase())) {
            assertEquals(read, get("$sales?q=$found")["items"].single(), found)
        }
        for (missing in listOf("shopee", "2026-12", "_")) assertTrue(get("$sales?q=$missing")["items"].isEmpty, missing)
        get("$sales?q=" + "x".repeat(101), 400)
        assertEquals(read, get("$sales/${saved["id"].stringValue()}"))
        get("$sales/${UUID.randomUUID()}", 404)
        assertEquals(read, get("$sales?after=2026-11-28~2000-01-01T00:00~${UUID.randomUUID()}")["items"].single())
        assertTrue(get("$sales?after=2026-11-27~2000-01-01T00:00~${UUID.randomUUID()}")["items"].isEmpty)
        get("$sales?after=ontem~x~y", 400)
        assertEquals(1, get("$sales/products").single()["balance"]["reserved"].intValue())
        assertEquals(5, get("$sales/products").single()["balance"]["physical"].intValue())
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}")
    fun finishedInventoryAndCompetingSalesNeverOverdraw() {
        publish()
        val sales = "/api/units/$plant/sales"
        val opening = "$sales/products/$product/opening/${UUID.randomUUID()}"
        put(opening, mapOf("quantity" to 1))
        put(opening, mapOf("quantity" to 1))
        put(opening, mapOf("quantity" to 2), 409)
        put(opening, mapOf("quantity" to "1"), 400)
        val sale = saleOf("productId" to product, "quantity" to 1, "date" to "2026-11-27", "channel" to "Loja", "unitPrice" to "2")
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        mvc.put("$sales/${UUID.randomUUID()}") {
                            with(admin)
                            contentType = MediaType.APPLICATION_JSON
                            content =
                                json.writeValueAsString(sale)
                        }.andReturn().response.status
                    },
                )
            }.map { it.get(15, TimeUnit.SECONDS) }.sorted()
            assertEquals(listOf(200, 409), results)
        } finally {
            pool.shutdownNow()
        }
        val summary = get("$sales/products").single()["balance"]
        assertEquals(0, summary["available"].intValue())
        assertEquals(1, summary["opening"].intValue())
        for (invalid in listOf(
            mapOf("channel" to ""),
            mapOf("channel" to "x".repeat(121)),
            mapOf("unitPrice" to "1.999"),
            mapOf("quantity" to -1),
            mapOf("quantity" to 1.5),
            mapOf("quantity" to 2147483648L),
        )) {
            put("$sales/${UUID.randomUUID()}", sale + invalid, 400)
        }
        val row = get(sales)["items"].single()
        for (different in listOf(
            mapOf("quantity" to 2),
            mapOf("date" to "2026-11-26"),
            mapOf("channelId" to "ml"),
            mapOf("unitPrice" to "3"),
        )) {
            put("$sales/${row["id"].stringValue()}", sale + different, 409)
        }
    }

    @Test fun salesLedgersOnlyAcceptNewRowsWithTheCorrectionMessage() {
        val sales = "/api/units/$plant/sales"
        val id = UUID.randomUUID()
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 2))
        put("$sales/$id", saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 2, "channel" to "Loja", "unitPrice" to "1"))
        val dispatch = UUID.randomUUID()
        put("$sales/$id/dispatches/$dispatch", mapOf("date" to "2026-11-27", "quantity" to 1))
        val credit = mapOf("date" to "2026-11-27", "quantity" to 1, "reason" to "Acordo")
        put("$sales/$id/dispatches/$dispatch/adjustments/${UUID.randomUUID()}", credit)
        for (sql in listOf(
            "update product_sale set quantity=3 where request_id=?",
            "delete from product_sale where request_id=?",
            "update sale_dispatch set quantity=2 where sale_id=?",
            "delete from sale_dispatch where sale_id=?",
            "update sale_return_event set quantity=2 where sale_id=?",
            "delete from sale_return_event where sale_id=?",
        )) {
            val refused = assertThrows<DataAccessException>(sql) { db.update(sql, id) }
            assertTrue(refused.mostSpecificCause.message.orEmpty().contains("Lançamento só aceita inclusão; corrija por estorno"), sql)
        }
        // Da venda, só os totais e o cancelamento mudam.
        db.update("update product_sale set adjusted=adjusted where request_id=?", id)
    }
}
