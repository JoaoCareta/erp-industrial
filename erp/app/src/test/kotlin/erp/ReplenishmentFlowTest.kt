package erp

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.*
import java.time.LocalDate
import java.util.UUID

/** Planejamento: a reposição pelo consumo real do período. */
@SpringBootTest
@AutoConfigureMockMvc
class ReplenishmentFlowTest : OrderScenario() {
    @Test fun filtersPurchasesAndCalculatesReplenishmentFromActualMovements() {
        val material = plate()
        val path = "/api/units/$plant/purchases"
        val key = UUID.randomUUID()
        val body = mapOf(
            "materialId" to material,
            "unitId" to unit,
            "quantity" to "10",
            "amount" to "140",
            "date" to "2026-11-27",
            "supplier" to "Madeiras Sul",
        )
        assertTrue(get("$path/materials").any { it["id"].stringValue() == material.toString() })
        put("$path/$key", body)
        for (diff in listOf(
            mapOf("unitId" to UUID.randomUUID()),
            mapOf("materialId" to UUID.randomUUID()),
            mapOf("quantity" to "2"),
            mapOf("date" to "2026-11-28"),
            mapOf("supplier" to "Outra"),
            mapOf("amount" to "2"),
        )) {
            put("$path/$key", body + diff, 409)
        }
        for (diff in listOf(
            mapOf("supplier" to ""),
            mapOf("supplier" to "x".repeat(161)),
            mapOf("amount" to "1.111"),
            mapOf("amount" to "0.00"),
        )) {
            put("$path/${UUID.randomUUID()}", body + diff, 400)
        }
        val sum = "$path/summary?materialId=$material"
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=Sul")["amount"].stringValue())
        // B7: o resumo limpa o fornecedor como o histórico (Search.of): espaço e invisível sobrando não mudam o resultado.
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier= Sul\u200B ")["amount"].stringValue())
        // Volta ao 10/10, 3.10: o filtro roda no banco sem diferenciar caixa, e `%` é texto, não curinga.
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=madeiras sul")["amount"].stringValue())
        // Terceiro dia, T1-08: nem acento ("madeirás" acha "Madeiras").
        assertEquals("140.00", get("$sum&from=2026-11-27&until=2026-11-27&supplier=madeirás sul")["amount"].stringValue())
        assertTrue(get("$sum&from=2026-11-27&until=2026-11-27&supplier=%25")["average"].isNull)
        get("$sum&supplier=${"x".repeat(101)}", 400)
        for (filter in listOf("from=2026-11-28", "until=2026-11-26", "supplier=Nenhum")) assertTrue(get("$sum&$filter")["average"].isNull)
        get("$sum&from=2026-11-28&until=2026-11-27", 400)
        assertEquals(1, get(path)["items"].size())
        // P5.1: os filtros do histórico rodam no banco; o estorno marca só as compras da página.
        val bought = get(path)["items"].single()
        assertEquals(key.toString(), bought["id"].stringValue())
        assertFalse(bought["reversed"].booleanValue())
        for (filter in listOf("id=$key", "materialId=$material", "supplier=sul", "supplier=súl", "from=2026-11-27", "until=2026-11-27")) {
            assertEquals(bought, get("$path?$filter")["items"].single(), filter)
        }
        for (filter in listOf(
            "id=${UUID.randomUUID()}",
            "materialId=${UUID.randomUUID()}",
            "supplier=_",
            "from=2026-11-28",
            "until=2026-11-26",
        )) {
            assertTrue(get("$path?$filter")["items"].isEmpty, filter)
        }
        get("$path?from=2026-11-28&until=2026-11-27", 400)
        get("$path?after=x", 400)
        put("$path/${UUID.randomUUID()}/reversal", status = 404)
        val planning = "/api/units/$plant/planning/replenishment?material=$material&from=2026-06-01&until=2027-05-31"
        assertTrue(get("$planning&basis=available&threshold=11")["reorder"].booleanValue())
        assertTrue(get("$planning&basis=physical&threshold=10")["reorder"].booleanValue())
        // Terceiro dia, T2-02: sem limite, 0 contra 0 é saldo suficiente, como no Resumo semanal; o limite 0 digitado repõe.
        val empty = "/api/units/$plant/planning/replenishment?material=${plate()}&from=2026-11-01&until=2026-11-07"
        assertFalse(get(empty)["reorder"].booleanValue())
        assertTrue(get("$empty&threshold=0")["reorder"].booleanValue())
        assertFalse(get("$planning&threshold=9")["reorder"].booleanValue())
        for (offset in listOf(-1081, 1081)) get("$planning&offset=$offset", 400)
        get("$planning&basis=other&threshold=1", 400)
        get("$planning&basis=physical&threshold=-1", 400)
        get(planning.replace(material.toString(), UUID.randomUUID().toString()) + "&basis=physical&threshold=0", 404)
    }

    @Test fun replenishmentCountsActualConsumptionInTheSelectedInterval() {
        val material = plate()
        open(material)
        publish(material to "0.3")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 10, material = material, used = "12"))
        db.rewritingLedger("stock_movement", "production_stage_report") {
            db.update("update stock_movement set occurred_at='2026-11-02 01:00:00' where plant_id=? and kind='consumption'", plant)
            db.update("update production_stage_report set occurred_at='2026-11-02 01:00:00' where plant_id=?", plant)
        }
        val date = java.time.LocalDate.parse("2026-11-01")
        val shift = get("/api/units/$plant/dashboard?from=$date&until=$date").single { it["kind"].stringValue() == "stage" }
        assertEquals("2026-11-01T22:00-03:00", shift["date"].stringValue())
        fun check(from: java.time.LocalDate, until: java.time.LocalDate, status: Int = 200) =
            get("/api/units/$plant/planning/replenishment?from=$from&until=$until&basis=available&material=$material&offset=-180", status)
        assertEquals("12", check(date, date)["consumed"].stringValue())
        assertFalse(check(date, date)["reorder"].booleanValue())
        val local = "/api/units/$plant/planning/replenishment?from=$date&until=$date&material=$material"
        assertEquals("12", get(local)["consumed"].stringValue())
        assertEquals("0", get("$local&offset=0")["consumed"].stringValue())
        assertEquals("0", check(date.plusDays(1), date.plusDays(2))["consumed"].stringValue())
        assertEquals("0", check(date.minusDays(2), date.minusDays(1))["consumed"].stringValue())
        assertEquals("A data final vem antes da inicial.", check(date.plusDays(1), date, 400)["error"].stringValue())
        // ADR 0016: o limite digitado no simulador tem no máximo duas casas.
        assertEquals("12", get("$local&threshold=12.5")["consumed"].stringValue())
        assertEquals("Informe no máximo 2 casas decimais.", get("$local&threshold=12.125", 400)["error"].stringValue())
    }

    @Test fun replenishmentWithoutOffsetUsesTheFactoryCalendar() {
        db.update("insert into plant_calendar(plant_id,time_zone) values(?,?)", plant, "UTC")
        val material = plate()
        open(material)
        publish(material to "0.3")
        val id = UUID.randomUUID()
        val path = "$base/$id"
        put(path, command())
        put("$path/release")
        put("$path/reports/${UUID.randomUUID()}", work(quantity = 10, material = material, used = "12"))
        db.rewritingLedger("stock_movement", "production_stage_report") {
            db.update("update stock_movement set occurred_at='2026-11-02 01:00:00' where plant_id=? and kind='consumption'", plant)
        }
        fun consumed(day: String) =
            get("/api/units/$plant/planning/replenishment?from=$day&until=$day&material=$material")["consumed"].stringValue()
        assertEquals("0", consumed("2026-11-01"))
        assertEquals("12", consumed("2026-11-02"))
    }
}
