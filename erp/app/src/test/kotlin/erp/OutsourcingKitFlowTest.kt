package erp

import erp.harness.Races
import erp.outsourcing.application.LotClosed
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.DataAccessException
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import java.time.LocalDate
import java.util.UUID

/** Terceiros: a remessa por kit, o pendente e o que se paga dela. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class OutsourcingKitFlowTest : OrderScenario() {
    @Test fun kitServiceReleasesFullContractOnlyAfterTheLastDelivery() {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command())
        put("$base/$id/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to id,
                "contractUnit" to "kit",
                "quantity" to 100,
                "date" to "2026-11-26",
                "partner" to "Montagem externa",
                "unitPrice" to "2",
            ),
        )
        val body = mapOf("date" to "2026-11-27", "returned" to 95, "lost" to 5, "note" to "Parcial")
        assertEquals(5, put("$shipment/returns/${UUID.randomUUID()}", body)["pending"].intValue())
        val receivedLine = get("$base/$id/receipt-lines").single()
        put(
            "$base/$id/corrections/${UUID.randomUUID()}",
            mapOf(
                "receiptId" to receivedLine["id"].stringValue(),
                "revision" to 0,
                "counted" to 96,
                "reason" to "Recontagem acima da quantidade entregue",
            ),
            409,
        )
        val current = "/api/units/$plant/dashboard/current/outsourcing"
        val pending = get(current)["rows"].single()
        assertEquals("produto", pending["unit"].stringValue())
        assertEquals(1, pending["openLots"].intValue())
        assertEquals(5, pending["pending"].intValue())
        assertEquals(shipment.substringAfterLast('/'), pending["lots"].single()["shipmentId"].stringValue())
        put("$base/$id/finished-receipts/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$base/$id/closure", mapOf("reason" to "Lote em aberto"), 409)
        val dashboard = "/api/units/$plant/dashboard/management/outsourcing"
        assertEquals("0.00", get("$dashboard?from=2026-11-27&until=2026-11-27")["total"].stringValue())
        val last = "$shipment/returns/${UUID.randomUUID()}"
        val final = body + mapOf("date" to "2026-11-30", "returned" to 5, "lost" to 0)
        put(last, final, 409)
        val supplement = "$shipment/supplements/${UUID.randomUUID()}"
        val replacement = mapOf("date" to "2026-11-30", "quantity" to 5, "note" to "Reposição de componentes")
        put(supplement, replacement)
        put(supplement, replacement)
        assertEquals(0, put(last, final)["pending"].intValue())
        put(last, final)
        assertTrue(get(current)["rows"].isEmpty)
        put("$shipment/returns/${UUID.randomUUID()}", final, 409)
        val result = get("$dashboard?from=2026-11-30&until=2026-11-30")
        assertEquals("200.00", result["total"].stringValue())
        assertEquals(shipment.substringAfterLast('/'), result["entries"].single()["sourceId"].stringValue())
        // Varredura (A13): a Gestão mostra a OS como as outras telas, "OS-0001", e não "OS 1".
        val label = result["entries"].single()["label"].stringValue()
        assertTrue(Regex(" · OS-[0-9]{4,}$").containsMatchIn(label), label)
        assertEquals(100, get("$base/$id/finished-receipts")["received"].intValue())
    }

    /**
     * Terceiro dia, Q1-11: 5 kits a R$ 0,80, 4 voltam e 1 se perde, e a reposição não vem. "Encerrar com a perda" libera o lote
     * no dia do clique pelas 4 devolvidas (R$ 3,20), zera o pendente, recusa o complemento e não paga duas vezes na repetição.
     */
    @Test fun closingAKitLotWithLossPaysOnlyTheReturnedOnce(events: ApplicationEvents) {
        publish()
        val id = UUID.randomUUID()
        put("$base/$id", command(kits = 5))
        put("$base/$id/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to id, "contractUnit" to "kit", "quantity" to 5, "partner" to "Montagem", "unitPrice" to "0.80")
        put(shipment, lot + ("date" to "2026-11-25"))
        val closure = "$shipment/closure/${UUID.randomUUID()}"
        // Com kits ainda no terceiro, não há o que encerrar.
        assertEquals(
            "Ainda há peças com o terceiro: registre o retorno ou a perda antes de encerrar.",
            put(closure, status = 409)["error"].stringValue(),
        )
        put("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 3, "lost" to 1, "note" to "Parcial"))
        put("$shipment/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "returned" to 1, "lost" to 0, "note" to "Última"))
        val current = "/api/units/$plant/dashboard/current/outsourcing"
        assertEquals(1, get(current)["rows"].single()["pending"].intValue())
        val management = "/api/units/$plant/dashboard/management/outsourcing?$ANY_YEAR"
        assertEquals("0.00", get(management)["total"].stringValue())

        val clerk = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            clerk,
            group,
            System.getenv("OIDC_ISSUER"),
            clerk.toString(),
            "Consulta de terceiros",
        )
        db.update("insert into user_policy(plant_id,account_id) values(?,?)", plant, clerk)
        db.update(
            "insert into person_rule(plant_id,account_id,permission_key,decision) values(?,?,'outsourcing.open','allow')",
            plant,
            clerk,
        )
        put(closure, actor = user(clerk), status = 403)
        put("/api/units/$plant/outsourcing/${UUID.randomUUID()}/closure/${UUID.randomUUID()}", status = 404)

        val closed = put(closure)
        assertEquals(0, closed["pending"].intValue())
        assertEquals(0, closed["withPartner"].intValue())
        assertEquals("3.20", closed["serviceOnReturned"].stringValue())
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        assertTrue(java.time.LocalDate.parse(closed["releasedOn"].stringValue()) in today.minusDays(1)..today.plusDays(1))
        assertEquals(closed, put(closure))
        assertEquals(closed, get(shipment).unsigned())
        assertEquals("Lote encerrado.", put("$shipment/closure/${UUID.randomUUID()}", status = 409)["error"].stringValue())
        // O encerramento fica gravado com o autor, uma vez só por lote (outro id é recusado e nada se grava); a liberação aponta
        // para a última devolução, como a conclusão normal (a chave estrangeira vale), e a Gestão lança o lote uma vez só.
        val key = UUID.fromString(shipment.substringAfterLast('/'))
        val row = db.queryForMap("select id,closed_on,actor_subject,actor_issuer from external_closure where shipment_id=?", key)
        assertEquals(closure.substringAfterLast('/'), row["id"].toString())
        assertEquals(closed["releasedOn"].stringValue(), row["closed_on"].toString())
        assertEquals(account.toString(), row["actor_subject"])
        assertEquals(System.getenv("OIDC_ISSUER"), row["actor_issuer"])
        assertEquals(1, db.queryForObject("select count(*) from external_closure where shipment_id=?", Int::class.java, key))
        val last = db.queryForObject(
            "select id from external_return where shipment_id=? and returned>0 order by received desc limit 1",
            UUID::class.java,
            key,
        )
        assertEquals(last, db.queryForObject("select release_event from external_shipment where id=?", UUID::class.java, key))
        assertEquals(1, db.queryForObject("select count(*) from outsourcing_management_posting where source_id=?", Int::class.java, key))
        assertThrows<DataAccessException> { db.update("update external_closure set closed_on='2026-01-01' where shipment_id=?", key) }
        assertThrows<DataAccessException> { db.update("delete from external_closure where shipment_id=?", key) }
        put("$shipment/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-28", "quantity" to 1, "note" to "Reposição"), 409)
        val another = mapOf("date" to "2026-11-28", "returned" to 0, "lost" to 1, "note" to "Mais uma")
        put("$shipment/returns/${UUID.randomUUID()}", another, 409)

        assertTrue(get(current)["rows"].isEmpty)
        val posted = get(management)
        assertEquals("3.20", posted["total"].stringValue())
        assertEquals(shipment.substringAfterLast('/'), posted["entries"].single()["sourceId"].stringValue())
        assertEquals(0, get("/api/units/$plant/outsourcing/summary").single()["pending"].intValue())
        // O fato sai uma vez, na gravação; a repetição e as recusas não publicam.
        assertEquals(listOf(4), events.stream(LotClosed::class.java).map { it.returned }.toList())
    }

    @Test fun backdatedKitDeliveryReconcilesDailySupplierStockBeforeRecognizingTheWholeLot() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "quantity" to 10,
                "unitPrice" to "2",
                "partner" to "Oficina",
                "date" to "2026-11-25",
            ),
        )
        fun deliver(date: String, good: Int, lost: Int, status: Int = 200) = put(
            "$shipment/returns/${UUID.randomUUID()}",
            mapOf("date" to date, "returned" to good, "lost" to lost, "note" to "Conferência"),
            status,
        )
        fun supply(date: String, note: String) = mapOf("date" to date, "quantity" to 1, "note" to note)

        val loss = deliver("2026-11-26", 0, 2)
        assertEquals(10, loss["pending"].intValue())
        assertEquals(8, loss["withPartner"].intValue())
        assertFalse(loss.has("remaining"), "o saldo com o terceiro sai só em withPartner")
        assertEquals(0, get("$base/$order/finished-receipts")["received"].intValue())

        val first = "$shipment/supplements/${UUID.randomUUID()}"
        put(first, supply("2026-11-27", " "), 400)
        put(first, supply("2026-11-27", "a".repeat(501)), 400)
        put(first, supply("2026-11-27", "Reposição de uma peça"))
        val second = "$shipment/supplements/${UUID.randomUUID()}"
        put(second, supply("2026-11-30", "Segunda reposição"))

        // Only nine kits were physically possible on the 29th, before the second replacement.
        deliver("2026-11-29", 10, 0, 409)
        assertEquals(0, get("$base/$order/finished-receipts")["received"].intValue())
        assertEquals(1, deliver("2026-11-30", 9, 0)["pending"].intValue())
        val closed = deliver("2026-11-29", 1, 0)
        assertEquals(0, closed["pending"].intValue())
        assertEquals("2026-11-30", closed["releasedOn"].stringValue())
        val period = "/api/units/$plant/dashboard/management/outsourcing"
        assertEquals("0.00", get("$period?from=2026-11-29&until=2026-11-29")["total"].stringValue())
        assertEquals("20.00", get("$period?from=2026-11-30&until=2026-11-30")["total"].stringValue())
        assertEquals(10, get("$base/$order/finished-receipts")["received"].intValue())
    }

    /**
     * Volta ao 10/10, 9.4: o pendente do resumo é a conta de `ExternalLot.pending` copiada no SQL. Com perda e complemento
     * nos dois contratos, ele é a soma do pendente de cada lote, que o domínio calcula.
     */
    @Test fun theSummaryPendingIsTheSumOfEachLotPending() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 10))
        put("$base/$order/release")
        val root = "/api/units/$plant/outsourcing"
        val kits = "$root/${UUID.randomUUID()}"
        val lot = mapOf("orderId" to order, "contractUnit" to "kit", "unitPrice" to "2", "partner" to "Oficina", "date" to "2026-11-25")
        put(kits, lot + mapOf("quantity" to 10))
        put("$kits/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 3, "lost" to 2, "note" to "Conferência"))
        put("$kits/supplements/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 1, "note" to "Reposição"))
        val pieces = UUID.randomUUID()
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,
            actor_subject,actor_issuer,contract_unit,release_on_completion)
            values(?,?,?,0,'Oficina anterior','2026-11-25',10,2,?,?,'piece',false)""",
            plant,
            pieces,
            order,
            account.toString(),
            System.getenv("OIDC_ISSUER"),
        )
        put("$root/$pieces/returns/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "returned" to 6, "lost" to 1, "note" to "Parcial"))
        val lots = get(root)["items"].toList()
        val summary = get("$root/summary").toList()
        assertEquals(listOf("kit", "piece"), summary.map { it["contractUnit"].stringValue() })
        assertEquals(listOf(7L, 3L), summary.map { it["pending"].longValue() })
        summary.forEach { row ->
            val unit = row["contractUnit"].stringValue()
            val each = lots.filter { it["contractUnit"].stringValue() == unit }.sumOf { it["pending"].longValue() }
            assertEquals(each, row["pending"].longValue())
        }
    }

    @Test
    @Tag("concurrency")
    @Races(
        "PUT /api/units/{plant}/outsourcing/{key}/returns/{event}",
        "PUT /api/units/{plant}/sales/{id}/dispatches/{event}",
        "PUT /api/units/{plant}/sales/{id}/cancellation",
    )
    fun simultaneousFinalDeliveriesAndDispatchCancellationUseEachBalanceOnce() {
        publish()
        val order = UUID.randomUUID()
        put("$base/$order", command(kits = 5))
        put("$base/$order/release")
        val shipment = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
        put(
            shipment,
            mapOf(
                "orderId" to order,
                "contractUnit" to "kit",
                "quantity" to 5,
                "date" to "2026-11-26",
                "partner" to "Montagem",
                "unitPrice" to "2",
            ),
        )
        val final = mapOf("date" to "2026-11-27", "returned" to 5, "lost" to 0, "note" to "Última entrega")
        assertEquals(listOf(200, 409), compete(List(2) { "$shipment/returns/${UUID.randomUUID()}" to final }).sorted())
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val confirm = saleOf("date" to "2026-11-27", "productId" to product, "quantity" to 5, "channel" to "Loja", "unitPrice" to "40")
        put(sale, confirm)
        val shipping = mapOf("date" to "2026-11-27", "quantity" to 5)
        assertEquals(
            listOf(200, 409),
            compete(
                listOf(
                    "$sale/dispatches/${UUID.randomUUID()}" to shipping,
                    "$sale/cancellation" to mapOf("date" to "2026-11-27"),
                ),
            ).sorted(),
        )
        val status = put(sale, confirm)["status"].stringValue()
        val b = get("$sales/products").single()["balance"]
        assertEquals(0, b["reserved"].intValue())
        assertEquals(if (status == "cancelled") 5 else 0, b["physical"].intValue())
        assertEquals(b["physical"], b["available"])
        assertEquals(
            "10.00",
            get("/api/units/$plant/dashboard/management/outsourcing?from=2026-11-27&until=2026-11-27")["total"].stringValue(),
        )
    }

    @Test fun mixedKitLotsAndLocalReceiptsConsumeSeparatedPartsOnce() {
        publish()
        val id = UUID.randomUUID()
        val order = "$base/$id"
        val planning = "/api/units/$plant/planning"
        val version = "$planning/products/$product/versions/1"
        val day = "2026-11-27"
        put(order, command(kits = 6))
        put("$order/release")
        movePart(wheel, "opening", 24, "Seis conjuntos de quatro rodas")
        put("$planning/orders/$id/separations/${UUID.randomUUID()}", mapOf("quantity" to 6))

        fun contract(partner: String, kits: Int, price: String): String {
            val path = "/api/units/$plant/outsourcing/${UUID.randomUUID()}"
            put(
                path,
                mapOf(
                    "orderId" to id,
                    "contractUnit" to "kit",
                    "date" to day,
                    "quantity" to kits,
                    "partner" to partner,
                    "unitPrice" to price,
                ),
            )
            return path
        }
        fun delivery(good: Int, lost: Int) = mapOf("date" to day, "returned" to good, "lost" to lost, "note" to "Conferido")
        fun assertAssembly(kits: Int) {
            val receipt = get("$order/finished-receipts")
            assertEquals(kits, receipt["received"].intValue())
            assertEquals(kits, receipt["stock"].intValue())
            assertEquals(kits, get("$version/orders").single()["separations"].single()["consumed"].intValue())
            val part = get("$version/capacity")["parts"].single()
            assertEquals(listOf(24 - 4 * kits, 24 - 4 * kits, 0), listOf("ready", "reserved", "free").map { part[it].intValue() })
        }

        val first = contract("Oficina A", 3, "2.50")
        val second = contract("Oficina B", 2, "7.50")
        val local = "$order/finished-receipts/${UUID.randomUUID()}"
        put(local, mapOf("quantity" to 2), 409)
        assertAssembly(0)
        put(local, mapOf("quantity" to 1))
        val partial = "$first/returns/${UUID.randomUUID()}"
        put(partial, delivery(2, 1))
        put(partial, delivery(2, 1))
        put("$second/returns/${UUID.randomUUID()}", delivery(2, 0))
        assertAssembly(5)
        val management = "/api/units/$plant/dashboard/management/outsourcing?from=$day&until=$day"
        val released = get(management)
        assertEquals("15.00", released["total"].stringValue())
        assertEquals(second.substringAfterLast('/'), released["entries"].single()["sourceId"].stringValue())

        put("$first/supplements/${UUID.randomUUID()}", mapOf("date" to day, "quantity" to 1, "note" to "Reposição"))
        val finalDelivery = "$first/returns/${UUID.randomUUID()}"
        put(finalDelivery, delivery(1, 0))
        put(finalDelivery, delivery(1, 0))
        assertAssembly(6)
        assertEquals(4, get("$order/receipt-lines").size())
        val closed = get(management)
        assertEquals("22.50", closed["total"].stringValue())
        assertEquals(
            mapOf(first.substringAfterLast('/') to "7.50", second.substringAfterLast('/') to "15.00"),
            closed["entries"].associate { it["sourceId"].stringValue() to it["amount"].stringValue() },
        )
    }
}
