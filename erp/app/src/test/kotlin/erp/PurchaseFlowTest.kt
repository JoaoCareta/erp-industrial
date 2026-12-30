package erp

import erp.purchasing.application.PurchaseRecorded
import erp.purchasing.application.PurchaseReversed
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import java.util.UUID

/** Compras: a entrada que cada compra faz no estoque e o estorno dela. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class PurchaseFlowTest : OrderScenario() {
    @Test fun purchasesRemainLinkedToPhysicalReceiptsAndReversals(events: ApplicationEvents) {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val row = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "100.00",
            "date" to "2026-11-27",
            "supplier" to "Madeireira",
        )
        val first = "$path/${UUID.randomUUID()}"
        put(first, row)
        put(first, row)
        val second = "$path/${UUID.randomUUID()}"
        put(second, row + ("amount" to "140.00"))
        balances(material, "20", "0", "20")
        val summary = get("$path/summary?materialId=$material")
        assertEquals("12.00", summary["average"].stringValue())
        assertEquals("14.00", summary["last"].stringValue())
        put("$second/reversal")
        put("$second/reversal")
        balances(material, "10", "0", "10")
        assertEquals(1, get(path)["items"].count { it["reversed"].booleanValue() })
        // Auditoria de UI: o histórico filtra as que valem ou as estornadas, junto do fornecedor e do cursor.
        fun found(query: String) = get("$path?$query")["items"].values().map { "$path/${it["id"].stringValue()}" }
        assertEquals(setOf(first, second), found("supplier=madeireira").toSet())
        assertEquals(listOf(first), found("state=valid"))
        assertEquals(listOf(second), found("state=reversed&supplier=madeireira"))
        assertEquals(listOf(second), found("state=reversed&after=2026-11-28~2000-01-01T00:00~${UUID.randomUUID()}"))
        assertTrue(found("state=reversed&supplier=outra").isEmpty())
        assertEquals("Situação da compra inválida.", get("$path?state=all", 400)["error"].stringValue())
        assertEquals("10.00", get("$path/summary?materialId=$material")["average"].stringValue())
        assertEquals(2, events.stream(PurchaseRecorded::class.java).count())
        assertEquals(1, events.stream(PurchaseReversed::class.java).count())
        // Terceiro dia, T1-15: o estorno da compra sai numa linha só no histórico, a da compra; o movimento que ela desfaz no
        // Estoque não ganha outra.
        val unitCode = get("/api/units/$plant/stock/materials/$material")["unitCode"].stringValue()
        assertTrue(
            db.queryForList("select reason from access_audit where action='stock.reverse' and target like ?", "$plant/$material/%")
                .isEmpty(),
        )
        // Dia na fábrica, R1-10: o estorno da compra diz o material no alvo e a quantidade com a unidade no motivo; T1-15: e a
        // data e o valor da compra estornada.
        val reversed = "$plant/${second.substringAfterLast('/')}"
        assertEquals(
            listOf("$reversed/Placa de MDF" to "10 $unitCode de Madeireira, compra de 2026-11-27: 140.00"),
            db.queryForList("select target,reason from access_audit where action='purchasing.reverse' and target like ?", "$reversed/%")
                .map { it["target"] to it["reason"] },
        )
        // O material desativado depois da compra sai do alvo; a compra e o motivo continuam no histórico.
        db.update("update item set active=false where id=?", material)
        put("$first/reversal")
        val inactive = "$plant/${first.substringAfterLast('/')}"
        assertEquals(
            listOf("$inactive/" to "10 $unitCode de Madeireira, compra de 2026-11-27: 100.00"),
            db.queryForList("select target,reason from access_audit where action='purchasing.reverse' and target like ?", "$inactive/%")
                .map { it["target"] to it["reason"] },
        )
    }

    /**
     * Quantidade da compra em texto decimal positivo com até duas casas (ADR 0016); negativo e zero recebem a mesma mensagem
     * (F0-B1).
     */
    @Test fun purchaseQuantityIsAPositiveDecimalWithUpToTwoPlaces() {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val row = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "amount" to "10.00",
            "date" to "2026-11-27",
            "supplier" to "Madeireira",
        )
        for ((quantity, error) in listOf(
            "1.125" to "Informe no máximo 2 casas decimais.",
            "1.1234567" to "Informe no máximo 2 casas decimais.",
            "1,5" to "Informe uma quantidade com até duas casas decimais.",
            "0" to "Informe uma quantidade positiva.",
            "-1" to "Informe uma quantidade positiva.",
            "-1.125" to "Informe uma quantidade positiva.",
        )) {
            assertEquals(error, put("$path/${UUID.randomUUID()}", row + ("quantity" to quantity), 400)["error"].stringValue(), quantity)
        }
        put("$path/${UUID.randomUUID()}", row + ("quantity" to 1), 400)
        put("$path/${UUID.randomUUID()}", row + ("quantity" to "1.12"))
        balances(material, "1.12", "0", "1.12")
    }

    /**
     * Dia na fábrica, A1-23: no extrato do Estoque, a entrada da compra diz a compra, o fornecedor e a data da compra, e só se
     * estorna em Compras, que desfaz a compra junto; a entrada manual continua estornável no Estoque.
     */
    @Test fun aPurchaseEntryNamesItsPurchaseInTheStockAndIsReversedOnlyInPurchasing() {
        val material = plate()
        val path = "/api/units/$plant/purchases/${UUID.randomUUID()}"
        val purchase = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "20",
            "amount" to "248.00",
            "date" to "2026-11-26",
            "supplier" to "Ferragens Silva",
        )
        val id = put(path, purchase)["id"].stringValue()
        val manual = UUID.randomUUID()
        put("${stock(material)}/receipts/$manual", mapOf("quantity" to "5", "unitId" to unit))
        val movements = get(stock(material))["movements"].values()
        val bought = movements.single { !it["purchase"].isNull }
        assertEquals(
            listOf(id, "Ferragens Silva", "2026-11-26"),
            listOf("id", "supplier", "date").map {
                bought["purchase"][it].stringValue()
            },
        )
        assertTrue(movements.single { it["requestId"].stringValue() == manual.toString() }["purchase"].isNull)
        val refused = put("${stock(material)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to bought["requestId"].stringValue()), 409)
        assertEquals("Esta entrada veio de uma compra: estorne a compra em Compras.", refused["error"].stringValue())
        put("${stock(material)}/reversals/${UUID.randomUUID()}", mapOf("sourceId" to manual.toString()))
        assertTrue(put("$path/reversal")["reversed"].booleanValue())
        balances(material, "0", "0", "0")
        // Revalidação da V12 e R1-10: o estorno feito no Estoque cita o material e a quantidade com a unidade; o da compra fica
        // só na linha da compra (Terceiro dia, T1-15).
        val unitCode = get(stock(material))["unitCode"].stringValue()
        assertEquals(
            listOf("Estorno do movimento de Placa de MDF: -5.000000 $unitCode"),
            db.queryForList(
                "select reason from access_audit where action='stock.reverse' and target like ?",
                String::class.java,
                "$plant/$material/%",
            ),
        )
        // Dia na fábrica, R1-04: o estorno da compra traz a compra da entrada que desfaz, para a origem dizer a compra.
        val undone = bought["requestId"].stringValue()
        val reversal = get(stock(material))["movements"].values().single { it["sourceId"].stringValue() == undone }
        assertEquals(listOf(id, "Ferragens Silva"), listOf("id", "supplier").map { reversal["sourcePurchase"][it].stringValue() })
        assertTrue(reversal["purchase"].isNull)
    }

    /** Caracterização (0.6): o estorno da compra não deixa o disponível do material negativo; a compra segue ativa. */
    @Test fun purchaseReversalCannotTakeStockAlreadyReservedForAnOrder() {
        val material = plate()
        publish(material to "0.30")
        val path = "/api/units/$plant/purchases"
        val purchase = "$path/${UUID.randomUUID()}"
        put(
            purchase,
            mapOf(
                "materialId" to material,
                "unitId" to unit,
                "quantity" to "10",
                "amount" to "100.00",
                "date" to "2026-11-27",
                "supplier" to "Madeireira",
            ),
        )
        val order = "$base/${UUID.randomUUID()}"
        put(order, command(kits = 10))
        put("$order/release")
        // Dia na fábrica, A1-25: a recusa diz o que está reservado, para qual OS, e o disponível.
        val code = get("/api/units/$plant/stock/materials/$material")["unitCode"].stringValue()
        val number = "OS-" + get(order)["number"].longValue().toString().padStart(4, '0')
        assertEquals(
            "Não dá para estornar 10 $code: 3 $code estão reservadas para a $number (disponível: 7 $code).",
            put("$purchase/reversal", status = 409)["error"].stringValue(),
        )
        balances(material, "10", "3", "7")
        assertFalse(get(path)["items"].single()["reversed"].booleanValue())
    }

    /** Caracterização (0.6): a busca de fornecedor do histórico aceita até 100 caracteres. */
    @Test fun purchaseHistorySearchesSuppliersWithUpTo100Characters() {
        val path = "/api/units/$plant/purchases"
        assertTrue(get("$path?supplier=${"x".repeat(100)}")["items"].isEmpty)
        assertEquals("Busque com até 100 caracteres.", get("$path?supplier=${"x".repeat(101)}", 400)["error"].stringValue())
    }
}
