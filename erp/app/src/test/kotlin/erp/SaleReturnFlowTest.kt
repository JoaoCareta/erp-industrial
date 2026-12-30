package erp

import erp.harness.Races
import erp.sales.application.SaleAdjusted
import erp.sales.application.SaleInspectionReversed
import erp.sales.application.SaleReturned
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
import java.util.UUID

/** Vendas: a devolução, a inspeção dela e o ajuste comercial. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class SaleReturnFlowTest : OrderScenario() {
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/dispatches/{dispatch}/inspections/{event}")
    fun competingInspectionsCannotReturnMoreThanWasShipped() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 10))
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "quantity" to 10, "reason" to "Devolução"))
        val returned = mapOf("date" to "2026-11-27", "good" to 8, "damaged" to 0, "reason" to "Inspeção")
        val inspections = List(2) { "$dispatch/inspections/${UUID.randomUUID()}" to returned }
        assertEquals(listOf(200, 409), raced(*inspections.toTypedArray()))
        assertEquals(listOf(28, 0, 28), kits(sales))
    }

    /** Dia na fábrica, A1-36: dois estornos da mesma inspeção ao mesmo tempo tiram os kits dela uma vez só. */
    @Test
    @Tag("concurrency")
    @Races("PUT /api/units/{plant}/sales/{id}/dispatches/{dispatch}/inspections/{inspection}/reversals/{event}")
    fun competingReversalsOfAnInspectionTakeItsKitsOnce() {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 30))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 10, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 10))
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-26", "quantity" to 10, "reason" to "Devolução"))
        val inspection = "$dispatch/inspections/${UUID.randomUUID()}"
        put(inspection, mapOf("date" to "2026-11-27", "good" to 8, "damaged" to 0, "reason" to "Inspeção"))
        assertEquals(listOf(28, 0, 28), kits(sales))
        val reversal = mapOf("date" to "2026-11-28", "reason" to "Lançada errada")
        val same = "$inspection/reversals/${UUID.randomUUID()}" to reversal
        assertEquals(listOf(200, 200), raced(same, same))
        assertEquals(listOf(20, 0, 20), kits(sales))
        val again = "$dispatch/inspections/${UUID.randomUUID()}"
        put(again, mapOf("date" to "2026-11-28", "good" to 8, "damaged" to 0, "reason" to "Inspeção certa"))
        val reversals = List(2) { "$again/reversals/${UUID.randomUUID()}" to reversal }
        assertEquals(listOf(200, 409), raced(*reversals.toTypedArray()))
        assertEquals(listOf(20, 0, 20), kits(sales))
    }

    /**
     * Dia na fábrica, A1-36: a inspeção física cabe só nos kits estornados da remessa, e a lançada errada é estornada: os
     * kits aproveitáveis saem do estoque de acabados, a remessa volta a aceitar inspeção e a mesma chave não grava de novo.
     */
    @Test fun aMistakenInspectionIsReversedAndItsKitsLeaveTheFinishedStock(events: ApplicationEvents) {
        val sales = "/api/units/$plant/sales"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 10))
        val sale = "$sales/${UUID.randomUUID()}"
        put(sale, saleOf("date" to "2026-11-23", "productId" to product, "quantity" to 8, "channel" to "Loja", "unitPrice" to "40"))
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        put(dispatch, mapOf("date" to "2026-11-24", "quantity" to 5))
        val returned = mapOf("date" to "2026-11-25", "good" to 2, "damaged" to 1, "reason" to "Teste sem estorno")
        assertEquals(
            "Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física.",
            put("$dispatch/inspections/${UUID.randomUUID()}", returned, 409)["error"].asString(),
        )
        put("$dispatch/adjustments/${UUID.randomUUID()}", mapOf("date" to "2026-11-25", "quantity" to 3, "reason" to "Devolução"))
        val inspection = UUID.randomUUID()
        put("$dispatch/inspections/$inspection", returned)
        assertEquals(listOf(7, 3, 4), kits(sales))
        val reversal = "$dispatch/inspections/$inspection/reversals/${UUID.randomUUID()}"
        val body = mapOf("date" to "2026-11-26", "reason" to "Os kits não voltaram")
        put(reversal, body + ("date" to "2026-11-24"), 409)
        put(reversal, body + ("reason" to " "), 400)
        put("$dispatch/inspections/${UUID.randomUUID()}/reversals/${UUID.randomUUID()}", body, 404)
        assertEquals(0, put(reversal, body)["inspected"].intValue())
        put(reversal, body)
        assertEquals(
            "Esta inspeção já foi estornada.",
            put("$dispatch/inspections/$inspection/reversals/${UUID.randomUUID()}", body, 409)["error"].asString(),
        )
        assertEquals(listOf(5, 3, 2), kits(sales))
        val shipment = get("$sale/dispatches").values().single()
        assertEquals(0, shipment["inspected"].intValue())
        assertEquals(
            listOf(inspection.toString(), "2", "1", "Teste sem estorno", "2026-11-26"),
            shipment["inspections"].values().single().let { i ->
                listOf("id", "good", "damaged", "reason", "reversedOn").map { i[it].asString() }
            },
        )
        // A remessa volta a aceitar a inspeção certa; os kits dela vendidos de novo não saem por estorno.
        val right = UUID.randomUUID()
        put("$dispatch/inspections/$right", returned + mapOf("good" to 3, "damaged" to 0, "reason" to "Inspeção certa"))
        put(
            "$sales/${UUID.randomUUID()}",
            saleOf(
                "date" to "2026-11-26",
                "productId" to product,
                "quantity" to 5,
                "channel" to "Loja",
                "unitPrice" to "40",
            ),
        )
        assertEquals(
            "O estorno tira 3 unidades aproveitáveis do estoque de acabados; disponível: 0 unidades.",
            put("$dispatch/inspections/$right/reversals/${UUID.randomUUID()}", body, 409)["error"].asString(),
        )
        assertEquals(listOf(3), events.stream(SaleInspectionReversed::class.java).map { it.quantity }.toList())
        val refused =
            assertThrows<DataAccessException> { db.update("delete from sale_inspection_reversal where inspection_id=?", inspection) }
        assertTrue(refused.mostSpecificCause.message.orEmpty().contains("Lançamento só aceita inclusão; corrija por estorno"))
    }

    @Test fun returnsStayWithinEachDispatchAndOnlyGoodKitsCanBeSoldAgain() {
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val day = "2026-11-27"
        val next = "2026-11-28"
        val confirmation = saleOf("date" to day, "quantity" to 5, "productId" to product, "channel" to "Loja", "unitPrice" to "10")
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        put(sale, confirmation)
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val dispatch = "$sale/dispatches"
        put("$dispatch/$first", mapOf("date" to day, "quantity" to 2))
        put("$dispatch/$second", mapOf("date" to day, "quantity" to 3))
        val inspection = mapOf("date" to next, "good" to 1, "damaged" to 1, "reason" to "Conferência do retorno")
        val credit = mapOf("date" to next, "quantity" to 3, "reason" to "Acordo comercial")
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection + ("good" to 2), 409)
        put("$dispatch/$first/adjustments/${UUID.randomUUID()}", credit, 409)
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection, 409)
        put("$dispatch/$first/adjustments/${UUID.randomUUID()}", credit + mapOf("date" to day, "quantity" to 2))
        put("$dispatch/$first/inspections/${UUID.randomUUID()}", inspection)
        put("$dispatch/$second/adjustments/${UUID.randomUUID()}", credit)
        val perDispatch = get(dispatch).associate { it["id"].stringValue() to (it["inspected"].intValue() to it["adjusted"].intValue()) }
        assertEquals(mapOf(first to (2 to 2), second to (0 to 3)), perDispatch)
        val posting = get("/api/units/$plant/dashboard/management/sales?from=$next&until=$next")
        assertEquals("-30.00", posting["total"].stringValue())
        assertEquals(second, posting["entries"].single()["dispatchId"].stringValue())

        val resale = "$sales/${UUID.randomUUID()}"
        put(resale, confirmation + mapOf("date" to next, "quantity" to 2), 409)
        put(resale, confirmation + mapOf("date" to next, "quantity" to 1))
        val balance = get("$sales/products").single()["balance"]
        assertEquals(listOf(5, 1, 1, 1, 0), listOf("sold", "returned", "physical", "reserved", "available").map { balance[it].intValue() })
    }

    @Test fun inspectionAndCommercialAdjustmentEnforceIndependentPlantGrants() {
        val operator = UUID.randomUUID()
        db.update(
            "insert into account(id,group_id,issuer,subject,name) values(?,?,?,?,?)",
            operator,
            group,
            System.getenv("OIDC_ISSUER"),
            operator.toString(),
            "Conferente",
        )
        db.update("insert into assignment(group_id,account_id,role_id,plant_id) values(?,?,'leader',?)", group, operator, plant)
        val session = user(operator)
        fun grant(action: String, enabled: Boolean) = grantOperation(operator, action, enabled)
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val dispatch = "$sale/dispatches/${UUID.randomUUID()}"
        val day = "2026-11-27"
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 2))
        put(sale, saleOf("date" to day, "quantity" to 2, "productId" to product, "channel" to "Loja", "unitPrice" to "12"))
        put(dispatch, mapOf("date" to day, "quantity" to 2))
        val inspect = mapOf("date" to day, "good" to 1, "damaged" to 0, "reason" to "Conferência")
        val credit = mapOf("date" to day, "quantity" to 1, "reason" to "Estorno")
        val adjustment = "$dispatch/adjustments/${UUID.randomUUID()}"
        val inspection = "$dispatch/inspections/${UUID.randomUUID()}"
        grant("sales.read", true)
        grant("sales.write", true)
        put(inspection, inspect, 403, session)
        put(adjustment, credit, actor = session)
        grant("sales.write", false)
        grant("stock.write", true)
        put("$dispatch/adjustments/${UUID.randomUUID()}", credit, 403, session)
        put(inspection, inspect, actor = session)
        grant("sales.read", false)
        put("$dispatch/inspections/${UUID.randomUUID()}", inspect, 403, session)
        val shipment = get("$sale/dispatches").single()
        assertEquals(1, shipment["adjusted"].intValue())
        assertEquals(1, shipment["inspected"].intValue())
        assertEquals(1, get("$sales/products").single()["balance"]["available"].intValue())
        assertEquals("12.00", get("/api/units/$plant/dashboard/management/sales?from=$day&until=$day")["total"].stringValue())
    }

    @Test fun aCommercialAdjustmentNeverSaysTheProductCameBack(events: ApplicationEvents) {
        val day = "2026-11-24"
        val sales = "/api/units/$plant/sales"
        val sale = "$sales/${UUID.randomUUID()}"
        val shipment = "$sale/dispatches/${UUID.randomUUID()}"
        fun physical() = get("$sales/products").single()["balance"]["physical"].intValue()
        put("$sales/products/$product/opening/${UUID.randomUUID()}", mapOf("quantity" to 5))
        put(sale, saleOf("date" to day, "productId" to product, "quantity" to 5, "channel" to "Loja", "unitPrice" to "10"))
        put(shipment, mapOf("date" to day, "quantity" to 5))

        val credit = mapOf("date" to day, "quantity" to 3, "reason" to "Acordo comercial")
        val adjustment = "$shipment/adjustments/${UUID.randomUUID()}"
        repeat(2) { put(adjustment, credit) }
        assertEquals(0, physical())
        assertEquals(listOf(3), events.stream(SaleAdjusted::class.java).map { it.quantity }.toList())
        assertEquals(0, events.stream(SaleReturned::class.java).count())

        put("$shipment/inspections/${UUID.randomUUID()}", mapOf("date" to day, "good" to 1, "damaged" to 1, "reason" to "Conferência"))
        assertEquals(1, physical())
        assertEquals(listOf(2), events.stream(SaleReturned::class.java).map { it.quantity }.toList())
        assertEquals(1, events.stream(SaleAdjusted::class.java).count())
    }
}
