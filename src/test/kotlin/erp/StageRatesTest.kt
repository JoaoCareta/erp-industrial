package erp

import erp.costs.domain.MaterialPrices
import erp.costs.domain.StageRates
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

@Tag("unit")
class StageRatesTest {
    @Test fun keepsCentsAndRejectsMoreDecimalsOrInvalidNames() {
        assertEquals(
            mapOf("Corte" to "10.00", "Limpeza" to "0.50", "Montagem" to "1234567890123.99"),
            StageRates.validate(mapOf("Corte" to "10", "Limpeza" to "0.5", "Montagem" to "1234567890123.99"))
                .mapValues { it.value.toPlainString() },
        )
        val tooMany = (0..StageRates.MAX).associate { "E$it" to "1" }
        for (input in listOf(
            emptyMap(),
            tooMany,
            mapOf("Corte" to "0.001"),
            mapOf("Corte" to "1,5"),
            mapOf("Corte" to "-1"),
            mapOf("Corte" to "12345678901234"),
            mapOf(" " to "1"),
            mapOf("x".repeat(StageRates.NAME_MAX + 1) to "1"),
        )) {
            assertThrows<DomainError.Invalid>(input.toString()) { StageRates.validate(input) }
        }
        assertEquals(StageRates.MAX, StageRates.validate(tooMany - "E0").size)
        assertEquals(1, StageRates.validate(mapOf("x".repeat(StageRates.NAME_MAX) to "0")).size)
    }

    @Test fun materialPricesUseIdsAndCents() {
        val id = UUID.randomUUID()
        assertEquals(mapOf(id to "12.30"), MaterialPrices.validate(mapOf(id.toString() to "12.3")).mapValues { it.value.toPlainString() })
        assertEquals(emptyMap<UUID, Any>(), MaterialPrices.validate(emptyMap()))
        val tooMany = (0..MaterialPrices.MAX).associate { UUID.randomUUID().toString() to "1" }
        for (input in listOf(
            mapOf("x" to "1"),
            mapOf(id.toString() to "1,5"),
            mapOf(id.toString() to "0.001"),
            mapOf(id.toString() to "-1"),
            tooMany,
        )) {
            assertThrows<DomainError.Invalid>(input.size.toString()) { MaterialPrices.validate(input) }
        }
    }
}
