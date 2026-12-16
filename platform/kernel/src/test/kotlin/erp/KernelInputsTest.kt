package erp

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Caps
import erp.shared.kernel.DecimalText
import erp.shared.kernel.DomainError
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Login
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.Search
import erp.shared.kernel.Text
import erp.shared.kernel.browserOffset
import erp.shared.kernel.isAboveCap
import erp.shared.kernel.isMoneyText
import erp.shared.kernel.moneyText
import erp.shared.kernel.pageCursor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.time.ZoneOffset

/** Auditoria 1.2: o que a auditoria tentou digitar é recusado pelos tipos do núcleo, com mensagem fixa. */
@Tag("unit")
class KernelInputsTest {
    private val today = LocalDate.of(2026, 12, 3)

    @Test fun businessDatesStayBetween2000AndToday() {
        assertEquals(today, BusinessDate.of(today, today))
        assertEquals(BusinessDate.FIRST, BusinessDate.of(BusinessDate.FIRST, today))
        for (date in listOf(LocalDate.of(1900, 1, 1), LocalDate.of(1999, 12, 31), today.plusDays(1), LocalDate.of(9999, 12, 31))) {
            assertEquals(
                "Informe uma data entre 01/01/2000 e hoje",
                assertThrows<DomainError.Invalid> {
                    BusinessDate.of(date, today)
                }.message,
            )
        }
        BusinessDate.period(LocalDate.of(2025, 3, 10), LocalDate.of(2026, 3, 10))
        assertEquals(
            "O período máximo é de 1 ano",
            assertThrows<DomainError.Invalid> { BusinessDate.period(LocalDate.of(2025, 3, 10), LocalDate.of(2026, 3, 11)) }.message,
        )
        assertThrows<DomainError.Invalid> { BusinessDate.period(BusinessDate.FIRST, BusinessDate.LAST_QUERY) }
        assertThrows<DomainError.Invalid> { BusinessDate.period(LocalDate.MIN, today) }
        assertThrows<DomainError.Invalid> { BusinessDate.period(today, LocalDate.MAX) }
    }

    /** Volta ao 10/10, 9.4: o fuso que o navegador informa é conferido no núcleo, a até 18 horas de UTC. */
    @Test fun theBrowserOffsetStaysWithinEighteenHoursOfUtc() {
        assertNull(browserOffset(null) { "fuso" })
        assertEquals(ZoneOffset.ofHours(-3), browserOffset(-180) { "fuso" })
        assertEquals(ZoneOffset.ofHours(18), browserOffset(1080) { "fuso" })
        assertEquals(ZoneOffset.ofHours(-18), browserOffset(-1080) { "fuso" })
        for (minutes in listOf(1081, -1081)) {
            assertEquals("Confira o fuso", assertThrows<DomainError.Invalid> { browserOffset(minutes) { "Confira o fuso" } }.message)
        }
    }

    /** Volta ao 10/10, 4.8: o início não passa do fim; sem uma das datas, não há o que conferir. */
    @Test fun aPeriodStartsNoLaterThanItEnds() {
        BusinessDate.ordered(today, today)
        BusinessDate.ordered(today.minusDays(1), today)
        BusinessDate.ordered(null, today)
        BusinessDate.ordered(today, null)
        BusinessDate.ordered(null, null)
        val reversed = assertThrows<DomainError.Invalid> { BusinessDate.ordered(today, today.minusDays(1)) }
        // Dia na fábrica, A1-27: a recusa diz o que conferir.
        assertEquals("A data inicial não pode ser posterior à data final", reversed.message)
    }

    @Test fun queryPeriodsMayTouchBothEndsOfTheSupportedRange() {
        BusinessDate.period(BusinessDate.FIRST, BusinessDate.FIRST)
        BusinessDate.period(BusinessDate.LAST_QUERY, BusinessDate.LAST_QUERY)
        for ((from, until) in listOf(
            BusinessDate.FIRST.minusDays(1) to BusinessDate.FIRST,
            BusinessDate.FIRST to BusinessDate.FIRST.minusDays(1),
            BusinessDate.LAST_QUERY.plusDays(1) to BusinessDate.LAST_QUERY,
            BusinessDate.LAST_QUERY to BusinessDate.LAST_QUERY.plusDays(1),
        )) {
            assertEquals(
                "Informe um período entre 2000 e 2100",
                assertThrows<DomainError.Invalid> { BusinessDate.period(from, until) }.message,
                "$from..$until",
            )
        }
    }

    /** O espaço e o hífen separam as palavras antes das letras, como no banco e na tela; caixa e acento só desempatam. */
    @Test fun theAlphabeticalOrderReadsWordByWord() {
        val names = listOf("Ana Zeta", "Ana-Clara", "Anabela", "Árvore", "José Alfa", "Jose Zeta", "Maria Teste", "Mariana Exemplo")
        assertEquals(names, names.reversed().sortedWith(Text.ALPHABETICAL))
    }

    /** Dia na fábrica, A2-12: a lista de uma mensagem leva vírgulas e "e" só antes do último, como a faixa da tela. */
    @Test fun aListInAMessageReadsLikeASentence() {
        assertEquals("a", Text.series(listOf("a")))
        assertEquals("a e b", Text.series(listOf("a", "b")))
        assertEquals("a, b e c", Text.series(listOf("a", "b", "c")))
    }

    /** Dia na fábrica, R1-11: toda recusa que vai à tela termina com ponto final, uma vez só. */
    @Test fun aRefusalEndsWithAFullStop() {
        assertEquals("Login em uso.", Text.sentence("Login em uso"))
        assertEquals("O cadastro foi alterado. Atualize a ficha.", Text.sentence("O cadastro foi alterado. Atualize a ficha."))
        assertEquals("Reservadas (disponível: 179 PL).", Text.sentence("Reservadas (disponível: 179 PL)"))
        assertEquals("Confirma?", Text.sentence("Confirma?"))
        assertEquals("Pronto!", Text.sentence("Pronto!"))
    }

    @Test fun textDropsControlAndInvisibleCharactersAndLimitsLength() {
        assertEquals("CAT", Text.clean(" C\u0000A\u200BT "))
        assertEquals("Ficha 2", Text.clean("Ficha\u00A02"))
        // A2-27: o ordinal fica como digitado, e o resto continua em NFKC; a chave segue igual à de "2a".
        assertEquals("2ª conferência do 1º lote", Text.clean(" 2ª conferência do 1º lote "))
        assertEquals("ABª", Text.clean("ＡＢª"))
        assertEquals(Text.key("2a conferencia"), Text.key("2ª conferência"))
        assertEquals("ABC", Text.of("ＡＢＣ", 3) { "x" })
        assertEquals(Text.key("CAT"), Text.key("cát"))
        assertEquals(Text.key("CAT"), Text.key("C\u200BAT"))
        val tooLong = "a".repeat(10_000)
        assertEquals("Nome longo", assertThrows<DomainError.Invalid> { Text.of(tooLong, 160) { "Nome longo" } }.message)
        assertThrows<DomainError.Invalid> { Text.of("\u200B ", 160) { "Vazio" } }
        assertEquals("a", Text.of(" a ", 1) { "x" })
        assertEquals("cafe ficha", Text.key(" Caf\u00E9 FICHA\u200B "))
    }

    @Test fun positiveDecimalsRejectZeroAndMalformedText() {
        assertEquals("0.01".toBigDecimal(), DecimalText.parsePositive("0.01") { "Positivo" })
        for (bad in listOf("0", "0.000000", "-1", "abc")) {
            assertEquals("Positivo", assertThrows<DomainError.Invalid> { DecimalText.parsePositive(bad) { "Positivo" } }.message, bad)
        }
    }

    @Test fun loginsAreLowercaseAsciiOnly() {
        for (ok in listOf("ana", "ana.silva", "op_01", "a-b", "x".repeat(Login.MIN), "x".repeat(Login.MAX))) assertTrue(Login.valid(ok), ok)
        for (bad in listOf(
            "x".repeat(Login.MIN - 1),
            "Ana",
            "a\u200Bdmin",
            "joão",
            "ana silva",
            "x".repeat(Login.MAX + 1),
            "",
        )) {
            assertFalse(Login.valid(bad), bad)
        }
    }

    @Test fun moneyHasTwoPlacesAndACeiling() {
        assertEquals("0.00", moneyText("0", Caps.UNIT_PRICE) { "x" }.toString())
        assertEquals("1000000000.00", moneyText("1000000000", Caps.UNIT_PRICE) { "x" }.toString())
        for (bad in listOf("-1", "1.234", "1e18", "NaN", "abc", "1000000000.01", "9999999999999")) {
            assertEquals("Preço", assertThrows<DomainError.Invalid> { moneyText(bad, Caps.UNIT_PRICE) { "Preço" } }.message, bad)
        }
    }

    /** Volta ao 10/10, 5.3: a mensagem de recusa escreve o teto a partir do próprio `Caps`. */
    @Test fun aCeilingIsWrittenInBillions() {
        assertEquals("R$ 1 bilhão", Caps.text(Caps.UNIT_PRICE))
        assertEquals("R$ 100 bilhões", Caps.text(Caps.DOCUMENT))
    }

    /** Revalidação R3B: o teto como a tela escreve o valor, e o valor bem formado acima dele, que a recusa trata pelo teto. */
    @Test fun aCeilingIsAlsoWrittenAsTheScreenWritesAmounts() {
        assertEquals("R$ 1.000.000.000,00", Caps.amount(Caps.UNIT_PRICE))
        for (above in listOf("1000000000.01", "99999999999999", "99999999999999.5")) assertTrue(isAboveCap(above, Caps.UNIT_PRICE), above)
        for (not in listOf("1000000000", "1000000000.001", "-1", "1,5", "1e18", "")) assertFalse(isAboveCap(not, Caps.UNIT_PRICE), not)
    }

    @Test fun centsAreExactAndShareTheUnitPriceCeiling() {
        assertEquals("12.34", Money.ofCents(1234).toString())
        assertEquals(1234L, Money.of("12.34".toBigDecimal()).cents)
        assertEquals(Caps.UNIT_PRICE, Money.ofCents(Caps.UNIT_PRICE_CENTS).amount.stripTrailingZeros().toBigInteger().toBigDecimal())
        assertTrue(isMoneyText("100000000000", Caps.DOCUMENT))
        assertFalse(isMoneyText("100000000000.01", Caps.DOCUMENT))
        assertFalse(isMoneyText("1.234", Caps.DOCUMENT))
    }

    @Test fun pageCarriesTheCursorOfTheLastShownRowOnlyWhenAnotherPageExists() {
        val full = Page.of((1..Page.SIZE + 1).map { it to "x$it" }) { listOf(it.first, it.second) }
        assertEquals(Page.SIZE, full.items.size)
        assertEquals("${Page.SIZE}~x${Page.SIZE}", full.next)
        assertEquals(null, Page.of((1..Page.SIZE).toList()) { listOf(it) }.next)
        assertEquals(listOf(2, 4), Page.of(listOf(1, 2)) { listOf(it) }.map { it.map { n -> n * 2 } }.items)
        assertEquals(7L to "a", pageCursor("7~a", 2) { it[0].toLong() to it[1] })
        assertEquals(null, pageCursor(null, 1) { it })
        for (bad in listOf("7", "x~a")) assertThrows<DomainError.Invalid> { pageCursor(bad, 2) { it[0].toLong() } }
    }

    /** Caracterização (Fase 0): a busca das listas é limpa, limitada e acha `%`, `_` e `\` como texto; `in (...)` vai em lotes de 500. */
    @Test fun searchIsCleanBoundedAndMatchesLikeWildcardsLiterally() {
        assertNull(Search.of(null))
        assertNull(Search.of(" ​ "))
        assertEquals("Ana", Search.of(" A\u0000na "))
        assertEquals("x".repeat(Search.MAX), Search.of("x".repeat(Search.MAX)))
        assertEquals("Busque com até 100 caracteres", assertThrows<DomainError.Invalid> { Search.of("x".repeat(Search.MAX + 1)) }.message)
        assertEquals("%50\\% a\\_b c\\\\d%", Search.contains("50% a_b c\\d"))
        // Terceiro dia, T1-08: o banco compara sem caixa e sem acento ("sao jorge" acha "São Jorge").
        assertEquals("supplier collate utf8mb4_unicode_ci like ?", Search.like("supplier"))
        assertEquals(500, IN_CHUNK)
    }
}
