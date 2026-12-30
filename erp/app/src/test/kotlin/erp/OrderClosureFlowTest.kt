package erp

import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.harness.Races
import erp.production.application.OrderClosed
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.NegativeStock
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import java.util.UUID

/** O encerramento da OS: a reserva que volta, a perda, a repetição e o custo final. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class OrderClosureFlowTest @Autowired constructor(val negative: NegativeStock) : OrderScenario() {
    @Test fun reconcilesShortageAndClosesUnusedReservation() {
        val material = plate()
        publish(material to "0.30")
        open(material)
        val id = UUID.randomUUID()
        val order = "$base/$id"
        put(order, command())
        put("$order/release")
        put("$order/reports/${UUID.randomUUID()}", work(quantity = 1, material = material, used = "12"))
        finishRouting("$order", reported = 1)
        val receipts = "$order/finished-receipts"
        val original = UUID.randomUUID()
        put("$receipts/$original", mapOf("quantity" to 30))
        val committedSale = "/api/units/$plant/sales/${UUID.randomUUID()}"
        put(
            committedSale,
            mapOf(
                "date" to "2026-11-27",
                "productId" to product,
                "quantity" to 29,
                "unitPrice" to "10",
                "channel" to "Loja",
                "channelId" to channel,
            ),
        )
        val adjustment = "$order/corrections/${UUID.randomUUID()}"
        val input = mapOf("receiptId" to original, "revision" to 0, "counted" to 28, "reason" to "Recontagem física")
        val pending = put(adjustment, input)
        assertEquals("pending", pending["state"].stringValue())
        // A2-27: a divergência diz a OS, o produto e quantos kits ainda faltam no saldo, e a recusa de conciliar também.
        assertEquals(listOf("1", "1"), listOf(pending["missing"].asText(), get(receipts)["missing"].asText()))
        val listed = get("$base/corrections?order=$id&state=pending")["items"].single()
        val named = listOf(listed["orderNumber"].asText(), listed["productName"].asText())
        assertEquals(listOf(get(order)["number"].asText(), "Carrinho de madeira"), named)
        assertEquals(0, get(receipts)["stock"].intValue())
        put("$committedSale/dispatches/${UUID.randomUUID()}", mapOf("date" to "2026-11-27", "quantity" to 29), 409)
        assertEquals(
            "Para conciliar, o saldo do produto precisa cobrir 2 unidades e cobre 1: falta 1 unidade.",
            put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"), 409)["error"].stringValue(),
        )
        assertEquals("0", put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 1))["missing"].asText())
        put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"))
        assertTrue(get(receipts)["missing"].isNull)
        put("$adjustment/resolution", mapOf("reason" to "Conferência complementar"))
        assertEquals(29, get(receipts)["received"].intValue())
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        put("$order/closure", mapOf("reason" to "Lote encerrado"))
        balances(material, "88", "0", "88")
        assertEquals("closed", get(order)["status"].stringValue())
        put("$receipts/${UUID.randomUUID()}", mapOf("quantity" to 1), 409)
        put("$order/reports/${UUID.randomUUID()}", work(), 409)
    }

    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/production-orders/{id}/closure", "PUT /api/units/{plant}/production-orders/{id}/reports/{requestId}")
    fun closingDuringConsumptionReleasesOnlyTheUnspentReservation() {
        val material = plate()
        open(material)
        publish(material to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(material = material, used = "12"))
        balances(material, "88", "18", "70")

        val closure = mapOf("reason" to "Fim do lote", "materials" to listOf(mapOf("materialId" to material, "quantity" to "1")))
        val reportId = UUID.randomUUID()
        val report = work(material = material, used = "5")
        val reportPath = "$path/reports/$reportId"
        val (closeStatus, reportStatus) = compete(listOf("$path/closure" to closure, reportPath to report))
        assertEquals(200, closeStatus)
        assertTrue(reportStatus in listOf(200, 409), "Unexpected report status $reportStatus")
        val consumedBeforeClosure = reportStatus == 200
        val physical = if (consumedBeforeClosure) "82" else "87"
        val released = if (consumedBeforeClosure) "12" else "17"
        put("$path/closure", closure)
        put(reportPath, report, reportStatus)
        put("$path/reports/${UUID.randomUUID()}", report, 409)

        balances(material, physical, "0", physical)
        val statement = get(stock(material))
        val release = statement["releases"].single()
        assertEquals(id.toString(), release["orderId"].stringValue())
        assertEquals(released, release["quantity"].stringValue())
        val movements = statement["movements"].filter { it["reportId"]?.asString() == reportId.toString() }
        assertEquals("-1", statement["movements"].single { it["reportId"]?.asString() == id.toString() }["quantity"].stringValue())
        if (consumedBeforeClosure) {
            assertEquals("-5", movements.single()["quantity"].stringValue())
        } else {
            assertTrue(movements.isEmpty())
        }
        assertEquals("closed", get(path)["status"].stringValue())
    }

    /**
     * Economia, encerramento: a OS reservou 30 placas e 5 colas e apontou 12 placas. A perda de 1 placa sai da reserva e as 17
     * que sobram voltam ao livre; a perda de 7 colas leva as 5 reservadas e deixa o estoque em -2, com alerta. A repetição não
     * baixa de novo e o fato sai uma vez.
     */
    @Test fun closureWritesOffLossesThenReturnsTheRest(events: ApplicationEvents) {
        val plates = plate()
        val glue = plate()
        open(plates)
        open(glue, "5")
        publish(plates to "0.30", glue to "0.05")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(material = plates, used = "12"))
        val loss = { material: UUID, quantity: String -> mapOf("materialId" to material, "quantity" to quantity) }
        val closure = mapOf("reason" to "Fim do lote", "materials" to listOf(loss(plates, "1"), loss(glue, "7")))
        for ((typed, message) in listOf("0.125" to "Informe no máximo 2 casas decimais.", "0" to "Informe uma perda positiva.")) {
            val refused = put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to listOf(loss(plates, typed))), 400)
            assertEquals(message, refused["error"].stringValue())
        }
        val twice = put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to List(2) { loss(plates, "1") }), 409)
        assertEquals("Material repetido no encerramento.", twice["error"].stringValue())
        put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to listOf(loss(UUID.randomUUID(), "1"))), 409)
        balances(plates, "88", "18", "70")

        assertEquals("closed", put("$path/closure", closure)["status"].stringValue())
        put("$path/closure", closure)

        balances(plates, "87", "0", "87")
        balances(glue, "-2", "0", "-2")
        assertTrue(negative.alerts(PlantId(plant)).any { it.materialId == glue })
        assertEquals("-1", get(stock(plates))["movements"].single { it["reportId"]?.asString() == id.toString() }["quantity"].stringValue())
        val stored = db.queryForList(
            "select material_id,planned,actual from production_closure_material where plant_id=? and order_id=?",
            plant,
            id,
        ).associate { row -> row["material_id"].toString() to listOf("planned", "actual").map { row[it].toString() } }
        assertEquals(mapOf(plates.toString() to listOf("0.000000", "1.000000"), glue.toString() to listOf("0.000000", "7.000000")), stored)
        assertEquals(1, events.stream(OrderClosed::class.java).filter { it.orderId == id }.count())
    }

    /** A repetição do encerramento só vale com os mesmos dados: outra perda é recusada, e o estoque fica como estava. */
    @Test fun repeatingAClosureWithOtherLossesIsRefused() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val path = releasedPath()
        fun closure(vararg lost: String) =
            mapOf("reason" to "Fim do lote", "materials" to lost.map { mapOf("materialId" to plates, "quantity" to it) })
        put("$path/closure", closure())
        val before = get(stock(plates))
        assertEquals("Esta OS já foi encerrada com outros dados.", put("$path/closure", closure("2"), 409)["error"].stringValue())
        assertEquals(before, get(stock(plates)))
        balances(plates, "100", "0", "100")
    }

    /** No intermediário, a repetição que informa outro custo total também é recusada, e o custo gravado fica. */
    @Test fun repeatingAClosureWithAnotherTotalIsRefused() {
        val plates = plate()
        open(plates)
        val path = releasedIntermediate(plates)
        val closure = mapOf("reason" to "Fim do lote", "totalCost" to "300.00")
        put("$path/closure", closure)
        val refused = put("$path/closure", closure + ("totalCost" to "299.00"), 409)
        assertEquals("Esta OS já foi encerrada com outros dados.", refused["error"].stringValue())
        assertEquals("300.00", get(costsOf(path))["finalTotal"].stringValue())
    }

    /** A repetição com o mesmo motivo, as mesmas perdas e o mesmo custo, ou sem informar o custo, devolve a OS sem gravar nada. */
    @Test fun repeatingTheSameClosureChangesNothing(events: ApplicationEvents) {
        val plates = plate()
        open(plates)
        val path = releasedIntermediate(plates)
        val lost = listOf(mapOf("materialId" to plates, "quantity" to "2"))
        val closure = mapOf("reason" to "Fim do lote", "materials" to lost, "totalCost" to "300.00")
        val closed = put("$path/closure", closure)
        val before = get(stock(plates)) to get(costsOf(path))
        assertEquals(closed, put("$path/closure", closure))
        assertEquals(closed, put("$path/closure", closure - "totalCost"))
        assertEquals(before, get(stock(plates)) to get(costsOf(path)))
        balances(plates, "98", "0", "98")
        val id = path.substringAfterLast('/')
        val audited = db.queryForObject(
            "select count(*) from access_audit where action='production.close' and target=?",
            Int::class.java,
            "$plant/$id",
        )
        assertEquals(1, audited)
        assertEquals(1, events.stream(OrderClosed::class.java).filter { it.orderId.toString() == id }.count())
    }

    private fun costsOf(order: String) = "/api/units/$plant/costs/internal-orders/${order.substringAfterLast('/')}"

    private fun releasedPath(body: Map<String, Any> = command()): String = "$base/${UUID.randomUUID()}".also {
        put(it, body)
        put("$it/release")
    }

    /** Uma OS liberada e já estimada de um produto que abastece um intermediário e leva 1 [material] por unidade. */
    private fun releasedIntermediate(material: UUID): String {
        val producer = item(Kind.PRODUCT, "Placa interna")
        val sheet = Sheet(
            listOf(PieceLine(wheel, 1, listOf(RouteStep("Corte")))),
            listOf(MaterialLine(material, unit, java.math.BigDecimal.ONE)),
            StockOutput(plate(), unit),
        )
        val draft = sheets.create(GroupId(group), producer, sheet)
        sheets.publishIn(db, plant, GroupId(group), producer, draft, draft.revision, Actor("teste", "Engenharia"))
        return releasedPath(mapOf("productId" to producer, "version" to 1, "quantity" to 10)).also {
            put("${costsOf(it)}/estimate", mapOf("unitCost" to "4.00", "source" to "Ficha de custo do ensaio"))
        }
    }

    /** Sem perdas, o encerramento só devolve a reserva restante, como antes da conferência. */
    @Test fun closureWithoutMaterialsBehavesAsToday() {
        val plates = plate()
        open(plates)
        publish(plates to "0.30")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/closure", mapOf("reason" to "Fim do lote", "materials" to emptyList<Any>()))
        balances(plates, "100", "0", "100")
        assertEquals(0, db.queryForObject("select count(*) from production_closure_material where order_id=?", Int::class.java, id))
    }
}
