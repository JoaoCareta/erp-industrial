package erp.purchasing.domain

import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.api.PriceInUse
import erp.stock.api.PriceSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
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
            id(), material, unit,
            Quantity.of(
                quantity.toBigDecimal(),
            ),
            Money.of(amount.toBigDecimal()), LocalDate.parse(date), "Madeireira", id(), id(), false,
        )
        val rows = listOf(purchase("6", "84.00", "2026-11-27"), purchase("2", "20.00", "2026-11-26"))
        assertEquals(cost("14"), PurchaseMath.unitCosts(summed(rows), PriceMethod.LAST, emptyMap(), emptyMap(), zone).getValue(material))
        assertEquals(cost("13"), PurchaseMath.unitCosts(summed(rows), PriceMethod.AVERAGE, emptyMap(), emptyMap(), zone).getValue(material))
        val summary = PurchaseMath.summary(rows)
        assertEquals("104.00", summary.amount.toString())
        assertEquals("13.00", summary.average.toString())
        assertEquals("14.00", summary.last.toString())
        assertNull(PurchaseMath.summary(emptyList()).average)
        val inUse = PriceInUse(Money.of("14".toBigDecimal()), PriceSource.PURCHASE, rows[0].date)
        assertEquals(inUse, PurchaseMath.summary(rows) { inUse }.priceInUse)
        val hidden = PurchaseMath.summary(rows, false) { error("sem o campo de preços, não lê o preço em uso") }
        assertEquals(listOf(null, null, null, null), listOf(hidden.amount, hidden.average, hidden.last, hidden.priceInUse))
        assertEquals("8", hidden.quantity.toString())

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

    @Test fun aPurchaseWorthNothingIsRefusedAndOneCentIsAccepted() {
        for (zero in listOf("0", "0.00")) {
            val refusal = assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), id(), id(), BigDecimal.TEN, zero, day, "X") }
            assertEquals(PurchaseOrder.ZERO_AMOUNT, refusal.message)
        }
        assertEquals("0.01", PurchaseOrder.of(id(), id(), id(), BigDecimal.TEN, "0.01", day, "X").amount.toString())
    }

    @Test fun purchaseHistoryTravelsWithItsAmountsAndTheReversalMark() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val purchase =
            Purchase(key, key, key, Quantity.of("6.0".toBigDecimal()), Money.of("84".toBigDecimal()), day, "Madeireira", key, key, false)
        val row = """{"id":"$key","materialId":"$key","unitId":"$key","quantity":"6","amount":"84.00","date":"2026-11-02",""" +
            """"supplier":"Madeireira","movementId":"$key","reversalId":"$key","reversed":"""
        // Preço em uso, 11/12: o preço por unidade (R$ 84 por 6) vai junto, e sai com o amount sem o campo de preços.
        val unitPrice = ""","actorName":null,"unitPrice":"14.00"}"""
        assertEquals(
            "[${row}false$unitPrice,${row}true$unitPrice]",
            json.writeValueAsString(listOf(purchase, purchase.copy(reversed = true))),
        )
    }

    private val zone = ZoneId.of("America/Sao_Paulo")
    private val material = id()
    private val unit = id()

    /**
     * Dia na fábrica, R1-10: o estorno da compra diz no histórico de acessos a quantidade com a unidade e o fornecedor; Terceiro
     * dia, T1-15: e a data e o valor da compra, numa linha só. A tela põe a data em dd/mm/aaaa e o valor em reais.
     */
    @Test fun theReversalTellsTheQuantityWithItsUnit() {
        assertEquals("1000 PL de Madeireira, compra de 2026-11-02: 84.00", bought("2026-11-02", "1000.000000", "84").reversalReason("PL"))
        assertEquals("2.5 L de Madeireira, compra de 2026-11-02: 84.00", bought("2026-11-02", "2.50", "84").reversalReason("L"))
    }

    private fun bought(date: String, quantity: String, amount: String, unitId: UUID = unit) = Purchase(
        id(), material, unitId, Quantity.of(quantity.toBigDecimal()), Money.of(amount.toBigDecimal()), LocalDate.parse(date), "Madeireira",
        id(), id(), false,
    )

    /** As [rows], da mais recente para a mais antiga, somadas por material, como o banco as entrega. */
    private fun summed(rows: List<Purchase>) = rows.groupBy { it.materialId }.values.map { all ->
        Purchased(all.first(), all.map { it.quantity }.reduce(Quantity::plus), all.map { it.amount }.reduce(Money::plus))
    }

    /** Digitado às 12h (UTC) do dia [date]; no fuso da fábrica, o mesmo dia. */
    private fun typed(price: String, date: String) = MaterialPrice(Money.of(price.toBigDecimal()), LocalDate.parse(date).atTime(12, 0))
    private fun cost(text: String, unitId: UUID = unit) = UnitPrice(UnitCost.of(text.toBigDecimal()), unitId)

    /** A unidade do material de cada preço digitado. */
    private val units = mapOf(material to unit)

    /** Duas compras: a de 05/12 a R$ 14 e a de 01/12 a R$ 10, média R$ 13. */
    private val purchases = listOf(bought("2026-12-05", "6", "84.00"), bought("2026-12-01", "2", "20.00"))

    /** Composição, 1.1: o preço digitado depois da última compra vale nos dois métodos. */
    @Test fun aPriceTypedAfterTheLastPurchaseIsUsedByBothMethods() {
        val typed = mapOf(material to typed("12.50", "2026-12-07"))
        for (method in PriceMethod.entries) {
            assertEquals(
                mapOf(material to cost("12.5")),
                PurchaseMath.unitCosts(summed(purchases), method, typed, units, zone),
            )
        }
    }

    /** Composição, 1.1: a compra depois do preço digitado devolve o método escolhido. */
    @Test fun aPurchaseAfterTheTypedPriceUsesTheChosenMethod() {
        val typed = mapOf(material to typed("12.50", "2026-12-04"))
        assertEquals(mapOf(material to cost("14")), PurchaseMath.unitCosts(summed(purchases), PriceMethod.LAST, typed, units, zone))
        assertEquals(mapOf(material to cost("13")), PurchaseMath.unitCosts(summed(purchases), PriceMethod.AVERAGE, typed, units, zone))
    }

    /** Composição, 1.1: sem compra, vale o preço digitado; sem nenhum dos dois, o material fica fora do mapa. */
    @Test fun withoutPurchasesTheTypedPriceIsUsed() {
        val other = id()
        val typed = mapOf(other to typed("35.90", "2020-01-01"))
        val units = mapOf(other to unit)
        val bought = mapOf(PriceMethod.LAST to cost("14"), PriceMethod.AVERAGE to cost("13"))
        for ((method, price) in bought) {
            val costs = PurchaseMath.unitCosts(summed(purchases), method, typed, units, zone)
            assertEquals(mapOf(material to price, other to cost("35.9")), costs)
            assertEquals(emptyMap<UUID, UnitPrice>(), PurchaseMath.unitCosts(emptyList(), method, emptyMap(), emptyMap(), zone))
        }
    }

    /** O preço sai com a unidade em que está: a das compras ou, no digitado, a do material. */
    @Test fun thePriceComesWithTheUnitOfItsPurchases() {
        val former = id()
        val old = listOf(bought("2026-11-20", "10", "900.00", former))
        val typed = mapOf(material to typed("12.50", "2026-12-07"))
        for (method in PriceMethod.entries) {
            val price = PurchaseMath.unitCosts(summed(old), method, emptyMap(), emptyMap(), zone).getValue(material)
            assertEquals(cost("90", former), price)
            assertEquals(listOf(null, price.cost), listOf(price.inUnit(unit), price.inUnit(former)))
            assertNull(price.inUnit(null))
            assertEquals(mapOf(material to cost("12.5")), PurchaseMath.unitCosts(summed(old), method, typed, units, zone))
        }
    }

    /** O pedido de preço diz a unidade que a tela mostrava: só a do material passa. */
    @Test fun aTypedPriceNamesTheUnitOfTheMaterial() {
        MaterialPrice.requireUnit(unit, unit)
        val refused = assertThrows<DomainError.Conflict> { MaterialPrice.requireUnit(id(), unit) }
        assertEquals("A unidade do material mudou. Atualize a tela e informe o preço de novo", refused.message)
    }

    /** Composição, 1.1: digitado no mesmo dia da última compra é empate, e o empate fica com a compra. */
    @Test fun onATieThePurchaseWins() {
        val typed = mapOf(material to typed("12.50", "2026-12-05"))
        assertEquals(mapOf(material to cost("14")), PurchaseMath.unitCosts(summed(purchases), PriceMethod.LAST, typed, units, zone))
        assertEquals(mapOf(material to cost("13")), PurchaseMath.unitCosts(summed(purchases), PriceMethod.AVERAGE, typed, units, zone))
    }

    /** O dia do preço é o da fábrica: 01h (UTC) de 08/12 ainda é 07/12 em São Paulo, e empata com a compra de 07/12. */
    @Test fun theTypedDayIsThePlantDay() {
        val late = MaterialPrice(Money.of(BigDecimal.TEN), LocalDateTime.parse("2026-12-08T01:00"))
        assertEquals(LocalDate.parse("2026-12-07"), late.date(zone))
        assertEquals(LocalDate.parse("2026-12-08"), late.date(ZoneOffset.UTC))
        assertFalse(late.prevailsOver(bought("2026-12-07", "1", "1"), zone))
        assertTrue(late.prevailsOver(bought("2026-12-06", "1", "1"), zone))
        assertTrue(late.prevailsOver(null, zone))
    }

    /** O preço digitado tem duas casas, até R$ 1 bilhão (acima dele, a recusa diz o teto); a auditoria guarda o anterior. */
    @Test fun aTypedPriceKeepsCentsAndNamesThePreviousValue() {
        val stored = typed("35.90", "2026-12-07")
        val last = purchases.first()
        assertEquals(Money.of("35.9".toBigDecimal()), MaterialPrice.change(null, "35.9", last, zone))
        assertEquals(Money.of("36".toBigDecimal()), MaterialPrice.change(stored, "36", last, zone))
        assertEquals(Money.ZERO, MaterialPrice.change(null, "0", null, zone))
        assertEquals(Money.of("1000000000".toBigDecimal()), MaterialPrice.change(null, "1000000000", null, zone))
        for (text in listOf("1.001", "-1", "", "1,5")) {
            assertEquals(
                MaterialPrice.INVALID,
                assertThrows<DomainError.Invalid>(text) { MaterialPrice.change(null, text, null, zone) }.message,
            )
        }
        for (text in listOf("1000000000.01", "99999999999999")) {
            assertEquals(
                "Informe o preço por unidade de até R$ 1.000.000.000,00",
                assertThrows<DomainError.Invalid>(text) { MaterialPrice.change(null, text, null, zone) }.message,
            )
        }
        assertEquals("Placa: sem preço -> 1.50", MaterialPrice.audited("Placa", null, Money.of("1.5".toBigDecimal())))
        assertEquals("Placa: 35.90 -> 36.00", MaterialPrice.audited("Placa", stored, Money.of("36".toBigDecimal())))
    }

    /** Composição, decisão 6: o produto intermediário com ficha publicada tem o custo calculado e não aceita preço digitado. */
    @Test fun anIntermediateProductWithAPublishedSheetTakesNoTypedPrice() {
        MaterialPrice.requireTypable(calculated = false)
        val refused = assertThrows<DomainError.Conflict> { MaterialPrice.requireTypable(calculated = true) }
        assertEquals("O custo deste produto intermediário é calculado pela ficha publicada; ele não aceita preço digitado", refused.message)
    }

    /**
     * Correção 1 da Fase 2: o produto intermediário com ficha publicada tem o custo calculado em Custos; nenhum preço de Compras (o
     * digitado antes da ficha ou o de uma compra) fica em uso para ele, e nem é lido.
     */
    @Test fun anIntermediateProductWithAPublishedSheetHasACalculatedPriceInUse() {
        val typed = PriceInUse(Money.of("44".toBigDecimal()), PriceSource.TYPED, LocalDate.parse("2026-12-07"))
        assertEquals(PriceInUse(null, PriceSource.CALCULATED, null), MaterialPrice.inUse(calculated = true) { error("não lê") })
        assertEquals(typed, MaterialPrice.inUse(calculated = false) { typed })
        assertNull(MaterialPrice.inUse(calculated = false) { null })
    }

    /** Correção 1: repetir o preço digitado que já está em uso (mais recente que a última compra, ou sem compra) não grava. */
    @Test fun repeatingThePriceInUseChangesNothing() {
        assertNull(MaterialPrice.change(typed("35.90", "2026-12-07"), "35.9", purchases.first(), zone))
        assertNull(MaterialPrice.change(typed("35.90", "2026-12-01"), "35.90", null, zone))
    }

    /** Correção 1: vale o mais recente; repetir o preço que uma compra posterior passou para trás grava de novo, e audita. */
    @Test fun repeatingAPriceOvertakenByAPurchaseStoresItAgain() {
        val overtaken = typed("35.90", "2026-12-01")
        assertEquals(Money.of("35.9".toBigDecimal()), MaterialPrice.change(overtaken, "35.9", purchases.first(), zone))
        assertEquals("Placa: 35.90 -> 35.90", MaterialPrice.audited("Placa", overtaken, Money.of("35.9".toBigDecimal())))
    }

    /** Correção 1: digitado no dia da última compra é empate e vale a compra; repetir esse preço grava de novo. */
    @Test fun repeatingAPriceTiedWithThePurchaseStoresItAgain() {
        val tied = typed("35.90", "2026-12-05")
        assertFalse(tied.prevailsOver(purchases.first(), zone))
        assertEquals(Money.of("35.9".toBigDecimal()), MaterialPrice.change(tied, "35.90", purchases.first(), zone))
    }

    /**
     * Composição, 1.3: o preço em uso, com a origem, segue a regra do mais recente contra a última compra (o método LAST):
     * a compra vale o próprio preço por unidade, em reais, e a data dela; o digitado vale o dia em que foi digitado.
     */
    @Test fun thePriceInUseNamesItsSource() {
        val last = purchases.first()
        assertEquals(
            PriceInUse(Money.of("14".toBigDecimal()), PriceSource.PURCHASE, LocalDate.parse("2026-12-05"), "Madeireira"),
            PurchaseMath.inUse(last, null, zone),
        )
        val newer = typed("12.5", "2026-12-07")
        assertEquals(
            PriceInUse(Money.of("12.50".toBigDecimal()), PriceSource.TYPED, LocalDate.parse("2026-12-07")),
            PurchaseMath.inUse(last, newer, zone),
        )
        assertEquals(
            PriceInUse(Money.of("12.50".toBigDecimal()), PriceSource.TYPED, LocalDate.parse("2026-12-07")),
            PurchaseMath.inUse(null, newer, zone),
        )
        assertEquals(PurchaseMath.inUse(last, null, zone), PurchaseMath.inUse(last, typed("12.5", "2026-12-05"), zone))
        assertEquals(Money.of("3.33".toBigDecimal()), PurchaseMath.inUse(bought("2026-12-01", "3", "10"), null, zone)?.unitPrice)
        assertNull(PurchaseMath.inUse(null, null, zone))
        assertEquals(
            """{"unitPrice":"12.50","source":"typed","date":"2026-12-07","supplier":null}""",
            json.writeValueAsString(PurchaseMath.inUse(null, newer, zone)),
        )
        assertEquals(
            """{"unitPrice":"14.00","source":"purchase","date":"2026-12-05","supplier":"Madeireira"}""",
            json.writeValueAsString(PurchaseMath.inUse(last, null, zone)),
        )
    }

    /** Preço em uso, 11/12: cada compra mostra o preço por unidade, o valor total pela quantidade, em centavos. */
    @Test fun eachPurchaseKnowsItsUnitPrice() {
        assertEquals(Money.of("14".toBigDecimal()), purchases.first().unitPrice)
        assertEquals(Money.of("3.33".toBigDecimal()), bought("2026-12-01", "3", "10").unitPrice)
        assertEquals(Money.of("6.67".toBigDecimal()), bought("2026-12-01", "3", "20").unitPrice)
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

    /** Auditoria de UI: o histórico filtra as compras que valem ou as estornadas; outra situação é recusada. */
    @Test fun theHistoryStateIsValidOrReversed() {
        assertEquals(listOf(PurchaseState.VALID, PurchaseState.REVERSED), listOf("valid", "reversed").map(PurchaseState::parse))
        assertEquals(listOf("valid", "reversed"), PurchaseState.entries.map { "$it" })
        val unknown = assertThrows<DomainError.Invalid> { PurchaseState.parse("all") }
        assertEquals("Situação da compra inválida", unknown.message)
    }
}
