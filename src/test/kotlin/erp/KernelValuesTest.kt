package erp

import erp.access.domain.Decision
import erp.shared.kernel.DecimalText
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.Shown
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.keyed
import erp.shared.kernel.money
import erp.shared.kernel.plain
import erp.shared.kernel.stored
import erp.shared.web.ShownText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

/** Valores do núcleo: igualdade pelo valor, arredondamento e forma no contrato. */
@Tag("unit")
class KernelValuesTest {
    private fun d(text: String) = text.toBigDecimal()

    @Test fun moneyKeepsCentsAndComparesByValue() {
        assertEquals("12.35", Money.of(d("12.345")).toString())
        assertEquals("12.34", Money.of(d("12.344")).toString())
        assertEquals("10.00", Money.of(d("10")).toString())
        assertEquals(Money.of(d("10")), Money.of(d("10.000")))
        assertEquals(Money.of(d("10")).hashCode(), Money.of(d("10.00")).hashCode())
        assertEquals(d("1E+1").hashCode(), Money.of(d("10")).hashCode())
        assertNotEquals(Money.of(d("10")), Money.of(d("10.01")))
        assertFalse(Money.of(d("10")).equals(Quantity.of(d("10"))))
        assertEquals("30.00", (Money.of(d("12.50")) + Money.of(d("17.5"))).toString())
        assertEquals("125.00", (Money.of(d("12.50")) * 10).toString())
        assertEquals("0.00", Money.ZERO.toString())
        assertTrue(Money.of(d("1")) < Money.of(d("1.01")))
        assertEquals(d("3.33"), Money.of(d("10")).per(Quantity.of(d("3"))))
        assertEquals(d("3.3333"), Money.of(d("10")).per(Quantity.of(d("3")), 4))
        assertEquals(d("6.67"), Money.of(d("20")).per(Quantity.of(d("3"))))
    }

    @Test fun quantityIsExactAndPlain() {
        assertEquals("1.5", Quantity.of(d("1.500000")).toString())
        assertEquals("1000", Quantity.of(d("1E+3")).toString())
        assertEquals(Quantity.of(d("2")), Quantity.of(d("2.0")))
        assertEquals(Quantity.of(d("2")).hashCode(), Quantity.of(d("2.000")).hashCode())
        assertEquals(d("2").hashCode(), Quantity.of(d("2.000")).hashCode())
        assertNotEquals(Quantity.of(d("2")), Quantity.of(d("2.000001")))
        assertEquals(Quantity.of(d("3.25")), Quantity.of(d("1.25")) + Quantity.of(d("2")))
        assertEquals("0", Quantity.ZERO.toString())
        assertTrue(Quantity.of(d("0.000")).isZero)
        assertFalse(Quantity.of(d("0.001")).isZero)
        assertFalse(Quantity.of(d("10")).equals(Money.of(d("10"))))
        assertTrue(Quantity.of(d("0.1")) < Quantity.of(d("0.2")))
    }

    @Test fun valuesTravelAsDecimalText() {
        val json = JsonMapper.builder().addModule(erp.shared.web.ValueJson().kernelValues()).build()
        assertEquals(
            """{"amount":"10.00","quantity":"0.5"}""",
            json.writeValueAsString(
                mapOf(
                    "amount" to Money.of(d("10")),
                    "quantity" to Quantity.of(d("0.50")),
                ),
            ),
        )
    }

    @Test fun shownMoneyIsWrittenInBrazilianPortugueseWithThousands() {
        assertEquals("R$ 1.234,50", ShownText.text(Shown.Reais(Money.of(d("1234.5")))))
        assertEquals("R$ 1.234.567,00", ShownText.text(Shown.Reais(Money.of(d("1234567")))))
        assertEquals("R$ 0,05", ShownText.text(Shown.Reais(Money.of(d("0.05")))))
        assertEquals("R$ -1.000,00", ShownText.text(Shown.Reais(Money.of(d("-1000")))))
        assertEquals("12,5%", ShownText.text(Shown.Percent(d("12.50"))))
        assertEquals("texto", ShownText.text(Shown.Plain("texto")))
    }

    @Test fun decimalHelpersAndReason() {
        assertEquals("1.5", d("1.500").plain())
        assertEquals("100", d("1E+2").plain())
        assertEquals("1.01", d("1.005").money())
        assertTrue(d("999999999999.999999").fitsMaterialLedger())
        assertFalse(d("1000000000000").fitsMaterialLedger())
        assertFalse(d("0.0000001").fitsMaterialLedger())
        assertFalse(d("0").fitsMaterialLedger())
        assertTrue(DecimalText.matches("123456789012.123456"))
        assertFalse(DecimalText.matches("1234567890123"))
        assertFalse(DecimalText.matches("1.1234567"))
        assertEquals(d("0"), DecimalText.parse("0") { "x" })
        assertThrows<DomainError.Invalid> { DecimalText.parse("-1") { "x" } }
        assertEquals("Turno encerrado", Reason.of("  Turno encerrado ").text)
        assertEquals(500, Reason.of("r".repeat(500)).text.length)
        assertThrows<DomainError.Invalid> { Reason.of("   ") }
        assertThrows<DomainError.Invalid> { Reason.of("r".repeat(501)) }
        assertEquals("fábrica" to "grupo", PlantId("fábrica").toString() to GroupId("grupo").toString())
        assertEquals("fábrica" to "grupo", (PlantId("fábrica") as Any).toString() to (GroupId("grupo") as Any).toString())
    }

    @Test fun reasonDropsInvisibleCharacters() {
        assertThrows<DomainError.Invalid> { Reason.of("​‎") }
        assertEquals("Turno encerrado", Reason.of("​Turno encerrado‎").text)
    }

    @Test fun storedKeysResolveAndAnUnknownOneIsCorruptData() {
        assertEquals(Decision.DENY, stored<Decision>("deny"))
        assertEquals(null, keyed<Decision>("DENY"))
        assertEquals("Chave desconhecida: DENY", assertThrows<IllegalStateException> { stored<Decision>("DENY") }.message)
        assertEquals("Chave desconhecida: null", assertThrows<IllegalStateException> { stored<Decision>(null) }.message)
    }
}
