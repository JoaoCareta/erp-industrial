package erp.shared.web

import erp.shared.kernel.Caps
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.json.JsonMapper
import java.util.Optional

/** Valores do núcleo no JSON e no texto mostrado, e os limites da leitura do JSON. */
@Tag("unit")
class ValueJsonTest {
    private fun d(text: String) = text.toBigDecimal()

    @Test fun valuesTravelAsDecimalText() {
        val json = JsonMapper.builder().addModule(ValueJson().kernelValues()).build()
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

    /** Volta ao 10/10, 9.4: a quantidade gravada como texto num JSON (os materiais da OS) volta como `Quantity`. */
    @Test fun quantityIsReadBackFromItsText() {
        val json = JsonMapper.builder().addModule(ValueJson().kernelValues()).build()
        assertEquals(Quantity.of(d("0.5")), json.readValue("\"0.500\"", Quantity::class.java))
        assertEquals("\"1000\"", json.writeValueAsString(json.readValue("\"1E+3\"", Quantity::class.java)))
    }

    @Test fun shownMoneyIsWrittenInBrazilianPortugueseWithThousands() {
        assertEquals("R$ 1.234,50", ShownText.text(Shown.Reais(Money.of(d("1234.5")))))
        assertEquals("R$ 1.234.567,00", ShownText.text(Shown.Reais(Money.of(d("1234567")))))
        assertEquals("R$ 0,05", ShownText.text(Shown.Reais(Money.of(d("0.05")))))
        // Dia na fábrica, A1-33: o negativo leva o sinal antes do símbolo, como na tela.
        assertEquals("-R$ 1.000,00", ShownText.text(Shown.Reais(Money.of(d("-1000")))))
        assertEquals("12,5%", ShownText.text(Shown.Percent(d("12.50"))))
        assertEquals("texto", ShownText.text(Shown.Plain("texto")))
    }

    /** Volta ao 10/10, 6.5: os rótulos de tela que a aplicação montava saem daqui, com o mesmo texto. */
    @Test fun shownLabelsAreWrittenHere() {
        assertEquals("Ana (Removido)", ShownText.text(Shown.Account("Ana", removed = true)))
        assertEquals("Ana", ShownText.text(Shown.Account("Ana", removed = false)))
        assertEquals("Concluído", ShownText.text(Shown.Finished))
        assertEquals("produto", ShownText.text(Shown.ContractUnit(kit = true)))
        assertEquals("peça", ShownText.text(Shown.ContractUnit(kit = false)))
    }

    /** Volta ao 10/10, 9.4: o resumo de acesso da ficha da pessoa é escrito aqui, não no domínio do Acesso. */
    @Test fun accessSummaryIsWrittenHere() {
        assertEquals("Toda a unidade", ShownText.text(Shown.Reach(null)))
        assertEquals("Corte, Solda", ShownText.text(Shown.Reach(listOf("Corte", "Solda"))))
        assertEquals("", ShownText.text(Shown.Reach(emptyList())))
        assertEquals("Consultar, Registrar vendas", ShownText.text(Shown.Granted(listOf("Consultar", "Registrar vendas"))))
        assertEquals("Sem acesso", ShownText.text(Shown.Granted(emptyList())))
    }

    /** Volta ao 10/10, 9.4: os rótulos dos campos do quadro e da prévia saem daqui, com o mesmo texto. */
    @Test fun fieldLabelsAreWrittenHere() {
        assertEquals("Quantidade", ShownText.text(Shown.Label.Count))
        assertEquals("Produto", ShownText.text(Shown.Label.Product))
        assertEquals("Responsável", ShownText.text(Shown.Label.Responsible))
        assertEquals("Custo unitário estimado", ShownText.text(Shown.Label.EstimatedCost))
        assertEquals("Preço de referência · Loja", ShownText.text(Shown.Label.ReferencePrice("Loja")))
        assertEquals("Comissão · Loja", ShownText.text(Shown.Label.Commission("Loja")))
    }

    /** Volta ao 10/10, 4.10: no PATCH, o membro ausente conserva o valor, o `null` limpa e o número precisa ser inteiro. */
    @Test fun aClearableIntegerTellsAbsentFromNull() {
        val patch = JsonMapper.builder().build().readTree("""{"a":null,"b":7,"c":1.5,"d":"7","e":9223372036854775808}""")
        assertNull(patch.clearableLong("x", "x"))
        assertEquals(Optional.empty<Long>(), patch.clearableLong("a", "a"))
        assertEquals(Optional.of(7L), patch.clearableLong("b", "b"))
        for (key in listOf("c", "d", "e")) {
            assertEquals(key, assertThrows<DomainError.Invalid> { patch.clearableLong(key, key) }.message)
        }
    }

    /** Volta ao 10/10, 9.4: a forma do PATCH (campos aceitos, texto, booleano) é conferida aqui; o controlador só lê. */
    @Test fun anOptionalDecimalIsNullWhenAbsentOrNull() {
        val json = JsonMapper.builder().build()
        val body = json.readTree("""{"cost":"1.50","none":null}""")
        assertEquals("1.50", body.get("cost").optionalDecimalText("Custo"))
        assertNull(body.get("none").optionalDecimalText("Custo"))
        assertNull(body.get("absent").optionalDecimalText("Custo"))
        assertEquals("Custo", assertThrows<DomainError.Invalid> { json.readTree("1.5").optionalDecimalText("Custo") }.message)
    }

    @Test fun aPatchCarriesOnlyTheAcceptedFieldsAndTypes() {
        val json = JsonMapper.builder().build()
        val patch = json.readTree("""{"name":"Loja","active":true,"n":1}""")
        assertEquals("Loja", patch.optionalText("name", "nome"))
        assertNull(patch.optionalText("x", "nome"))
        assertEquals("nome", assertThrows<DomainError.Invalid> { patch.optionalText("n", "nome") }.message)
        assertEquals(true, patch.optionalBoolean("active", "ativo"))
        assertNull(patch.optionalBoolean("x", "ativo"))
        assertEquals("ativo", assertThrows<DomainError.Invalid> { patch.optionalBoolean("name", "ativo") }.message)
        patch.allow("name", "active", "n")
        for (bad in listOf("""{"name":"Loja","x":1}""", "{}", "[]", "1")) {
            val refusal = assertThrows<DomainError.Invalid> { json.readTree(bad).allow("name") }
            assertEquals("Confira os campos informados", refusal.message, bad)
        }
    }

    @Test fun integersHaveACeiling() {
        val json = JsonMapper.builder().build()
        assertEquals(Caps.KITS, json.readTree("${Caps.KITS}").integerAtLeast(1, "Kits", Caps.KITS))
        for (bad in listOf("0", "-1", "${Caps.KITS + 1}", "1.5", "\"7\"", "1e18", "2147483648")) {
            assertEquals("Kits", assertThrows<DomainError.Invalid> { json.readTree(bad).integerAtLeast(1, "Kits", Caps.KITS) }.message, bad)
        }
    }

    @Test fun jsonReadingHasLimits() {
        val mapper = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(READ_LIMITS).build()).build()
        assertThrows<StreamConstraintsException> { mapper.readTree("[".repeat(65) + "]".repeat(65)) }
        assertThrows<StreamConstraintsException> { mapper.readTree("1" + "0".repeat(40)) }
    }
}
