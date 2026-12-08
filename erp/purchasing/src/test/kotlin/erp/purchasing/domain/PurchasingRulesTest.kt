package erp.purchasing.domain

import erp.purchasing.api.PriceMethod
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Preço das compras e ordem de compra, sem banco. */
@Tag("unit")
class PurchasingRulesTest {
    private fun id() = UUID.randomUUID()
    private val day = LocalDate.parse("2026-11-02")
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    @Test fun purchasePricesUseTheNewestOrTheWeightedAverage() {
        val material = id()
        fun purchase(quantity: String, amount: String, date: String) = Purchase(
            id(), material, id(),
            Quantity.of(
                quantity.toBigDecimal(),
            ),
            Money.of(amount.toBigDecimal()), LocalDate.parse(date), "Madeireira", id(), id(), false,
        )
        val rows = listOf(purchase("6", "84.00", "2026-11-27"), purchase("2", "20.00", "2026-11-26"))
        assertEquals(UnitCost.of("14".toBigDecimal()), PurchaseMath.unitCosts(rows, PriceMethod.LAST).getValue(material))
        assertEquals(UnitCost.of("13".toBigDecimal()), PurchaseMath.unitCosts(rows, PriceMethod.AVERAGE).getValue(material))
        val summary = PurchaseMath.summary(rows)
        assertEquals("104.00", summary.amount.toString())
        assertEquals("13.00", summary.average.toString())
        assertEquals("14.00", summary.last.toString())
        assertNull(PurchaseMath.summary(emptyList()).average)

        val order = PurchaseOrder.of(rows[0].id, material, rows[0].unitId, "6".toBigDecimal(), "84", rows[0].date, " Madeireira ")
        order.requireSameAs(rows[0])
        assertThrows<DomainError.Conflict> { order.copy(supplier = "Outra").requireSameAs(rows[0]) }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1.234", day, "X") }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "100000000000.01", day, "X") }
        PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "100000000000", day, "X")
        for (size in listOf(1, 160)) {
            assertEquals(size, PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1", day, "X".repeat(size)).supplier.length)
        }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1", day, "X".repeat(161)) }
    }

    @Test fun purchaseHistoryTravelsWithItsAmountsAndTheReversalMark() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val purchase =
            Purchase(key, key, key, Quantity.of("6.0".toBigDecimal()), Money.of("84".toBigDecimal()), day, "Madeireira", key, key, false)
        val row = """{"id":"$key","materialId":"$key","unitId":"$key","quantity":"6","amount":"84.00","date":"2026-11-02",""" +
            """"supplier":"Madeireira","movementId":"$key","reversalId":"$key","reversed":"""
        assertEquals("[${row}false},${row}true}]", json.writeValueAsString(listOf(purchase, purchase.copy(reversed = true))))
    }

    /** Volta ao 10/10, 4.8: sem datas, o resumo vale o último ano até hoje; o período nunca passa de 1 ano. */
    @Test fun theSummaryWindowDefaultsToTheLastYear() {
        val today = LocalDate.parse("2026-12-07")
        val asked = mutableListOf<LocalDate>()
        val clock = { today.also { asked += it } }
        assertEquals(LocalDate.parse("2025-12-07") to today, PurchasePeriod.summary(null, null, clock))
        assertEquals(day to today, PurchasePeriod.summary(day, null, clock))
        assertEquals(listOf(today, today), asked)
        val early = LocalDate.parse("2025-01-10")
        assertEquals(early to LocalDate.parse("2026-01-10"), PurchasePeriod.summary(early, null, clock))
        assertEquals(LocalDate.parse("2025-11-02") to day, PurchasePeriod.summary(null, day) { error("com o fim, não lê o dia") })
        val start = LocalDate.parse("2026-01-10")
        assertEquals(start to day, PurchasePeriod.summary(start, day) { error("com o fim, não lê o dia") })
        assertEquals(3, asked.size)
        val longer = assertThrows<DomainError.Invalid> { PurchasePeriod.summary(early.minusDays(1), LocalDate.parse("2026-01-10"), clock) }
        assertEquals("O período máximo é de 1 ano", longer.message)
    }
}
