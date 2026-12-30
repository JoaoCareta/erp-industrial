package erp

import erp.shared.kernel.Actor
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.DecimalText
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.Revised
import erp.shared.kernel.SHEET_QUANTITY_REFUSAL
import erp.shared.kernel.Shown
import erp.shared.kernel.TYPED_DECIMALS_REFUSAL
import erp.shared.kernel.UnitCost
import erp.shared.kernel.dividedToCents
import erp.shared.kernel.dividedToNearest
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.fitsTyped
import erp.shared.kernel.keyed
import erp.shared.kernel.over
import erp.shared.kernel.plain
import erp.shared.kernel.requireSheetQuantity
import erp.shared.kernel.requireTyped
import erp.shared.kernel.requireUnchanged
import erp.shared.kernel.roundedToCents
import erp.shared.kernel.roundedTyped
import erp.shared.kernel.stored
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private enum class Shift(override val key: String) : Keyed {
    MORNING("manha"),
    NIGHT("noite"),
}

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
        assertEquals("351.30", (Money.of(d("117.10")) * Quantity.of(d("3"))).toString())
        assertEquals("0.13", (Money.of(d("0.25")) * Quantity.of(d("0.5"))).toString())
        assertEquals("0.43", (Money.of(d("117.10")) * Quantity.of(d("0.0037"))).toString())
        assertEquals("0.00", (Money.of(d("117.10")) * Quantity.ZERO).toString())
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

    /** Volta ao 10/10, 9.4: o custo unitário viaja tipado entre os contextos, com as 12 casas da conta intermediária. */
    @Test fun unitCostKeepsTheIntermediatePrecision() {
        assertEquals(d("2.000000000000"), UnitCost.of(d("2")).amount)
        assertEquals(d("0.000000000001"), UnitCost.of(d("0.0000000000005")).amount)
        assertEquals(d("0.333333333333"), UnitCost.of(d("0.3333333333334")).amount)
        assertEquals("0.004", UnitCost.of(d("0.004")).toString())
        assertEquals(UnitCost.of(d("12.34")), UnitCost.of(d("12.340")))
        assertEquals(d("12.34").hashCode(), UnitCost.of(d("12.3400")).hashCode())
        assertNotEquals(UnitCost.of(d("12.34")), UnitCost.of(d("12.35")))
        assertFalse(UnitCost.of(d("1")).equals(Money.of(d("1"))))
    }

    @Test fun decimalHelpersAndReason() {
        assertEquals("1.5", d("1.500").plain())
        assertEquals("100", d("1E+2").plain())
        assertEquals(d("1.01"), d("1.005").roundedToCents())
        assertEquals(d("-1.01"), d("-1.005").roundedToCents())
        assertEquals(d("0.67"), d("2").dividedToCents(d("3")))
        assertEquals(d("0.33"), d("1").dividedToCents(d("3")))
        assertTrue(d("999999999999.999999").fitsMaterialLedger())
        assertFalse(d("1000000000000").fitsMaterialLedger())
        assertFalse(d("0.0000001").fitsMaterialLedger())
        assertFalse(d("0").fitsMaterialLedger())
        assertTrue(DecimalText.matches("123456789012.12"))
        assertFalse(DecimalText.matches("1234567890123"))
        assertFalse(DecimalText.matches("1,5"))
        assertEquals(d("0"), DecimalText.parse("0") { "x" })
        assertThrows<DomainError.Invalid> { DecimalText.parse("-1") { "x" } }
        assertEquals("Turno encerrado", Reason.of("  Turno encerrado ").text)
        assertEquals(500, Reason.of("r".repeat(500)).text.length)
        assertThrows<DomainError.Invalid> { Reason.of("   ") }
        assertThrows<DomainError.Invalid> { Reason.of("r".repeat(501)) }
        assertEquals("fábrica" to "grupo", PlantId("fábrica").toString() to GroupId("grupo").toString())
        assertEquals("fábrica" to "grupo", (PlantId("fábrica") as Any).toString() to (GroupId("grupo") as Any).toString())
    }

    /**
     * ADR 0016: todo decimal que uma pessoa digita (dinheiro, tempo, peso, quantidade) tem no máximo duas casas; a recusa tem uma
     * mensagem só, e o valor antigo com mais casas arredonda meio para cima ao preencher o campo ou na conversão de peça.
     */
    @Test fun typedDecimalsTakeAtMostTwoPlaces() {
        assertEquals(2, Limits.TYPED_SCALE)
        assertEquals("Informe no máximo 2 casas decimais", TYPED_DECIMALS_REFUSAL)
        for (ok in listOf("0.01", "1.5", "1.100", "999999999999.99")) assertTrue(d(ok).fitsTyped(), ok)
        for (bad in listOf("0", "-1", "0.125", "0.001", "1000000000000")) assertFalse(d(bad).fitsTyped(), bad)
        assertTrue(d("0").fitsTyped(zero = true))
        assertFalse(d("-0.01").fitsTyped(zero = true))
        assertFalse(d("0.125").fitsTyped(zero = true))
        assertEquals(d("1.25"), d("1.25").requireTyped())
        assertEquals(d("-1.20"), d("-1.20").requireTyped())
        assertEquals(TYPED_DECIMALS_REFUSAL, assertThrows<DomainError.Invalid> { d("0.125").requireTyped() }.message)
        assertEquals(d("0.13"), d("0.125").roundedTyped())
        assertEquals(d("0.08"), d("0.25").divide(d("3"), java.math.MathContext.DECIMAL128).roundedTyped())
        assertEquals(d("2.00"), d("2").roundedTyped())
        assertEquals(d("1.12"), DecimalText.parse("1.12") { "x" })
        assertEquals(TYPED_DECIMALS_REFUSAL, assertThrows<DomainError.Invalid> { DecimalText.parse("1.125") { "x" } }.message)
        assertEquals("x", assertThrows<DomainError.Invalid> { DecimalText.parse("1,5") { "x" } }.message)
    }

    /**
     * ADR 0018: a quantidade de matéria-prima digitada numa ficha aceita quatro casas, porque 1 GL de tinta rende 270 placas
     * (0,0037 GL por placa); a quinta casa tem a recusa própria, e a conversão de peça arredonda a quatro.
     */
    @Test fun sheetQuantitiesTakeAtMostFourPlaces() {
        assertEquals(4, Limits.SHEET_QUANTITY_SCALE)
        assertEquals("Informe no máximo 4 casas decimais", SHEET_QUANTITY_REFUSAL)
        assertEquals(d("0.0037"), d("0.0037").requireSheetQuantity())
        assertEquals(d("0.003700"), d("0.003700").requireSheetQuantity())
        assertEquals(SHEET_QUANTITY_REFUSAL, assertThrows<DomainError.Invalid> { d("0.00375").requireSheetQuantity() }.message)
        assertEquals(TYPED_DECIMALS_REFUSAL, assertThrows<DomainError.Invalid> { d("0.0037").requireTyped() }.message)
        val perPlate = d("1").divide(d("270"), java.math.MathContext.DECIMAL128)
        assertEquals(d("0.0037"), perPlate.roundedTyped(Limits.SHEET_QUANTITY_SCALE))
        assertEquals(d("0.0833"), d("0.25").divide(d("3"), java.math.MathContext.DECIMAL128).roundedTyped(Limits.SHEET_QUANTITY_SCALE))
    }

    /** Volta ao 10/10, 9.4: as taxas e a margem dos canais (centavos e pontos-base inteiros) arredondam aqui. */
    @Test fun wholeDivisionRoundsHalfAwayFromZero() {
        assertEquals(250L, 2_498_750L.dividedToNearest(10_000))
        assertEquals(400L, 4_000_000L.dividedToNearest(10_000))
        assertEquals(3L to -3L, 5L.dividedToNearest(2) to (-5L).dividedToNearest(2))
        assertEquals(1L to -1L, 1L.dividedToNearest(2) to (-1L).dividedToNearest(2))
        assertEquals(0L to 0L, 1L.dividedToNearest(3) to (-1L).dividedToNearest(3))
        assertEquals(6667L to -6667L, 20_000L.dividedToNearest(3) to (-20_000L).dividedToNearest(3))
    }

    @Test fun reasonRefusalNamesTheLimit() {
        assertEquals("Informe um motivo de até 500 caracteres", assertThrows<DomainError.Invalid> { Reason.of("") }.message)
    }

    @Test fun keyedEntriesAreFoundByTheirStableKey() {
        assertEquals(Shift.NIGHT, stored<Shift>("noite"))
        assertEquals(Shift.MORNING, stored<Shift>("manha"))
        assertEquals(Shift.NIGHT, keyed<Shift>("noite"))
        assertNull(keyed<Shift>("NIGHT"))
        assertEquals("Chave desconhecida: tarde", assertThrows<IllegalStateException> { stored<Shift>("tarde") }.message)
        assertThrows<IllegalStateException> { stored<Shift>(null) }
    }

    @Test fun keyedPageDropsTheSortColumnButKeepsItInTheCursor() {
        val rows = (1..Page.SIZE + 1).map { "item$it" to it * 10 }
        val page = Page.ofKeyed(rows) { item, sort -> listOf(sort, item) }
        assertEquals((1..Page.SIZE).map { "item$it" }, page.items)
        assertEquals("${Page.SIZE * 10}~item${Page.SIZE}", page.next)
        assertEquals(Page(listOf("a"), null), Page.ofKeyed(listOf("a" to 1)) { item, sort -> listOf(sort, item) })
    }

    @Test fun guardsRaiseInvalidOrConflictWithTheGivenMessage() {
        ensure(true) { "nunca" }
        ensureNoConflict(true) { "nunca" }
        assertEquals("ok", ensureNotNull("ok") { "nunca" })
        assertEquals("Inválido", assertThrows<DomainError.Invalid> { ensure(false) { "Inválido" } }.message)
        assertEquals("Ausente", assertThrows<DomainError.Invalid> { ensureNotNull(null as String?) { "Ausente" } }.message)
        assertEquals("Em uso", assertThrows<DomainError.Conflict> { ensureNoConflict(false) { "Em uso" } }.message)
    }

    @Test fun anEditFromAnotherRevisionIsAConflict() {
        requireUnchanged(2, 2)
        for ((actual, expected) in listOf(2 to 1, 1 to 2, 2 to null, null to 2, null to null)) {
            val refused = assertThrows<DomainError.Conflict> { requireUnchanged(actual, expected) }
            assertEquals("Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual", refused.message)
        }
        data class Record(val name: String, override val revision: Int = 1) : Revised<Record> {
            override fun at(revision: Int) = copy(revision = revision)
        }
        assertEquals(Record("novo"), Record("novo").over(null, null))
        assertEquals(Record("novo", 4), Record("novo").over(Record("velho", 3), 3))
        assertNull(Record("velho").over(Record("velho", 3), null))
        assertThrows<DomainError.Conflict> { Record("novo").over(Record("velho", 3), 2) }
    }

    @Test fun eventsAndShownValuesCarryWhatTheyWereBuiltWith() {
        val actor = Actor("https://idp/realms/industrial", "conta-1")
        assertEquals("https://idp/realms/industrial" to "conta-1", actor.issuer to actor.subject)
        assertEquals(GroupId("grupo"), CatalogChanged(GroupId("grupo")).group)
        assertEquals("Sem custo", Shown.Plain("Sem custo").text)
        assertEquals("Ana" to true, Shown.Account("Ana", true).let { it.name to it.removed })
        assertEquals(false, Shown.Account("Ana", false).removed)
        assertEquals(listOf(true, false), listOf(Shown.ContractUnit(true).kit, Shown.ContractUnit(false).kit))
        assertEquals(listOf("Corte"), Shown.Reach(listOf("Corte")).sectors)
        assertEquals(listOf("Ver"), Shown.Granted(listOf("Ver")).actions)
        assertEquals("Loja", Shown.Label.ReferencePrice("Loja").channel)
        assertEquals("Loja", Shown.Label.Commission("Loja").channel)
    }

    @Test fun reasonDropsInvisibleCharacters() {
        assertThrows<DomainError.Invalid> { Reason.of("​‎") }
        assertEquals("Turno encerrado", Reason.of("​Turno encerrado‎").text)
    }
}
