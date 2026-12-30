package erp

import erp.costs.domain.CalculatedCost
import erp.costs.domain.CostGap
import erp.costs.domain.CostRollup
import erp.costs.domain.EstimateSuggestion
import erp.costs.domain.InternalCost
import erp.costs.domain.MissingCost
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * Composição, 6.2: a estimativa da OS de produto intermediário vem preenchida com o custo calculado da ficha dele, com a precisão cheia
 * até a exibição (dinheiro com 2 casas) e a origem "Ficha do produto intermediário V<n>".
 */
@Tag("unit")
class EstimateSuggestionTest {
    private val painted = UUID.randomUUID()

    @Test fun theSuggestionIsTheCalculatedCostRoundedOnlyAtTheEnd() {
        val plate = UUID.randomUUID()
        val raw = CompositionInput(UUID.randomUUID(), "MDF", "Placa crua", plate, "PL", Quantity.of(BigDecimal.ONE))
        val composition = ItemComposition(painted, 3, listOf(raw), mapOf("Pintura" to Quantity.of(BigDecimal("6"))))
        val cost = CostRollup.calculated(
            composition,
            mapOf(raw.materialId to UnitPrice(UnitCost.of(BigDecimal("4.333")), plate)),
            mapOf("Pintura" to BigDecimal("50")),
        )
        assertEquals(0, BigDecimal("9.333").compareTo(cost.total))
        assertEquals(3, cost.version)
        assertEquals(EstimateSuggestion(Money.of(BigDecimal("9.33")), "Ficha do produto intermediário V3"), InternalCost.suggestion(cost))
    }

    @Test fun onlyAnOpenOrderWithoutEstimateWantsTheSuggestion() {
        val open = InternalCost.value(null, 0, 0, emptyList())
        val estimated = InternalCost.value(InternalCost(BigDecimal("4"), "Ensaio", null), 0, 0, emptyList())
        assertEquals(
            listOf(true, false, false),
            listOf(open to null, open to Instant.EPOCH, estimated to null).map { (valuation, closedAt) ->
                InternalCost.wantsSuggestion(valuation, closedAt)
            },
        )
    }

    @Test fun withoutACalculatedCostThereIsNoSuggestion() {
        assertNull(InternalCost.suggestion(null))
        assertNull(InternalCost.suggestion(CalculatedCost(painted, null, listOf(MissingCost(CostGap.PRICE, "Tinta")), 1)))
    }
}
