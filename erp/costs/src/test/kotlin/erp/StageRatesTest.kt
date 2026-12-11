package erp

import erp.costs.domain.StageRates
import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@Tag("unit")
class StageRatesTest {
    @Test fun keepsCentsAndRejectsMoreDecimalsOrInvalidNames() {
        assertEquals(
            mapOf("Corte" to "10.00", "Limpeza" to "0.50", "Montagem" to "1000000000.00"),
            StageRates.validate(mapOf("Corte" to "10", "Limpeza" to "0.5", "Montagem" to "1000000000"))
                .mapValues { it.value.toPlainString() },
        )
        val tooMany = (0..StageRates.STAGES_MAX).associate { "E$it" to "1" }
        for (input in listOf(
            emptyMap(),
            tooMany,
            mapOf("Corte" to "0.001"),
            mapOf("Corte" to "1,5"),
            mapOf("Corte" to "-1"),
            mapOf("Corte" to "12345678901234"),
            mapOf("Corte" to "1000000000.01"),
            mapOf(" " to "1"),
            mapOf("x".repeat(Limits.STEP_NAME + 1) to "1"),
        )) {
            assertThrows<DomainError.Invalid>(input.toString()) { StageRates.validate(input) }
        }
        assertEquals(StageRates.STAGES_MAX, StageRates.validate(tooMany - "E0").size)
        assertEquals(1, StageRates.validate(mapOf("x".repeat(Limits.STEP_NAME) to "0")).size)
        val cents = assertThrows<DomainError.Invalid> { StageRates.validate(mapOf("Corte" to "0.001")) }
        assertEquals("Informe o R$/hora de Corte com até duas casas decimais", cents.message)
        // Revalidação R3B: acima do teto, a recusa diz o teto, como a tela.
        for (above in listOf("1000000000.01", "99999999999999")) {
            val refused = assertThrows<DomainError.Invalid>(above) { StageRates.validate(mapOf("Corte" to above)) }
            assertEquals("Informe o R$/hora de Corte de até R$ 1.000.000.000,00", refused.message)
        }
    }

    /** Revalidação da V12: o histórico grava cada etapa com a taxa, sem o mapa do Kotlin; a tela põe a vírgula. */
    @Test fun changedRatesAreAuditedByStage() {
        val rates = StageRates.validate(mapOf("B-Secagem" to "30", "Corte" to "10.5"))
        assertEquals("B-Secagem: 30.00 · Corte: 10.50", StageRates.audited(rates))
    }
}
