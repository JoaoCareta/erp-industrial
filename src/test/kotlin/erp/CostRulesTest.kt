package erp

import erp.costs.domain.CostFields
import erp.costs.domain.CostLine
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InternalCost
import erp.costs.domain.InternalEstimate
import erp.costs.domain.Quote
import erp.costs.domain.RoutedMaterial
import erp.costs.domain.StageCost
import erp.costs.domain.StageRate
import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

/** Simulação de preço do kit e estimativa do custo interno, sem banco. */
@Tag("unit")
class CostRulesTest {
    private val mdf = RoutedMaterial(UUID.randomUUID(), "MDF", "PL", Quantity.of(BigDecimal("0.5")))
    private val glue = RoutedMaterial(UUID.randomUUID(), "Cola", "g", Quantity.of(BigDecimal("0.25")))
    private val prices = mapOf(mdf.materialId to BigDecimal("10"), glue.materialId to BigDecimal("4"))
    private val minutes = mapOf("Corte" to BigDecimal("3"), "Pintura" to BigDecimal("1.5"))
    private val shop = Estimate(
        "average",
        listOf(StageRate("Corte", rate = "60"), StageRate("Pintura", rate = "40")),
        "1",
        "Loja",
        "10",
        "5",
        "5",
        "1",
    )

    private fun quote(input: Estimate = shop, visible: CostFields = CostFields.ALL) =
        CostSimulation.quote(listOf(mdf, glue), listOf("Pintura", "Corte"), minutes, input, prices, visible)

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    @Test fun priceDividesDirectCostPlusFeeByWhatTheChannelLeaves() {
        assertEquals(
            Quote(
                listOf(CostLine("MDF", "0.5", "PL", "10.00", "5.00"), CostLine("Cola", "0.25", "g", "4.00", "1.00")),
                listOf(StageCost("Corte", "3", "60", "3.00"), StageCost("Pintura", "1.5", "40", "1.00")),
                "average", "1.00", "Loja", "6.00", "4.00", "11.00", "15.00",
            ),
            quote(),
        )
        assertEquals("120000.00", quote(shop.copy(commission = "50", tax = "25", margin = "24.99")).price)
        assertEquals(" x ", quote(shop.copy(channel = " x ")).channel)
        quote(shop.copy(channel = "x".repeat(120)))
    }

    @Test fun legacyAccountsSeeEveryFieldAndManagedOnesOnlyTheirGrants() {
        fun scope(legacy: Boolean) = erp.access.api.RecordScope(erp.shared.kernel.GroupId("g"), true, emptySet(), legacy) { field, _ ->
            field == "costs.data.prices"
        }
        assertEquals(CostFields.ALL, CostFields.of(scope(legacy = true)))
        assertEquals(CostFields(costs = false, prices = true, margin = false), CostFields.of(scope(legacy = false)))
    }

    @Test fun hiddenFieldsLeaveOnlyTheRecipe() {
        val hidden = quote(visible = CostFields(costs = false, prices = true, margin = true))
        assertEquals(listOf(StageCost("Corte", "3", null, null), StageCost("Pintura", "1.5", null, null)), hidden.stages)
        assertEquals(
            listOf(null, null, null, null, null),
            listOf(hidden.external, hidden.materialTotal, hidden.labor, hidden.direct, hidden.price),
        )
        assertEquals("Loja" to "average", hidden.channel to hidden.method)
        val noMargin = quote(visible = CostFields(costs = true, prices = true, margin = false))
        assertEquals("11.00" to null, noMargin.direct to noMargin.price)
        assertEquals(null, quote(visible = CostFields(costs = true, prices = false, margin = true)).price)
    }

    @Test fun withoutChannelTheSimulationIsOnlyIndustrial() {
        val industrial = shop.copy(channel = null, commission = null, tax = null, margin = null, fixedFee = "0")
        assertEquals("" to null, quote(industrial).let { it.channel to it.price })
        assertEquals("11.00", quote(industrial).direct)
        invalid { quote(industrial.copy(fixedFee = "1")) }
        invalid { quote(industrial.copy(commission = "1")) }
        invalid { quote(industrial.copy(tax = "1")) }
        invalid { quote(industrial.copy(margin = "1")) }
    }

    @Test fun inputsAreChecked() {
        invalid { quote(shop.copy(channel = "  ")) }
        invalid { quote(shop.copy(channel = "x".repeat(121))) }
        invalid { quote(shop.copy(tax = null)) }
        invalid { quote(shop.copy(commission = "50", tax = "25", margin = "25")) }
        invalid { quote(shop.copy(method = "median")) }
        invalid { quote(shop.copy(fixedFee = "1.234")) }
        invalid { quote(shop.copy(stages = shop.stages.take(1))) }
        val reais = "Informe valores em reais com até duas casas decimais"
        assertEquals(reais, invalid { quote(shop.copy(external = "x")) }.message)
        assertEquals(reais, invalid { quote(shop.copy(external = "1.234")) }.message)
        assertEquals(reais, invalid { quote(shop.copy(stages = shop.stages.map { it.copy(rate = "10.555") })) }.message)
    }

    @Test fun channelPercentagesTakeUpToSixDecimals() {
        quote(shop.copy(commission = "1.123456", tax = "0.000001", margin = "0"))
        val six = "Informe valores com até seis casas decimais"
        for (wrong in listOf("1.1234567", "-1", "1,5", "", "1e2")) {
            assertEquals(six, invalid { quote(shop.copy(commission = wrong)) }.message, wrong)
            assertEquals(six, invalid { quote(shop.copy(tax = wrong)) }.message, wrong)
            assertEquals(six, invalid { quote(shop.copy(margin = wrong)) }.message, wrong)
        }
    }

    @Test fun internalEstimateKeepsTheTrimmedSourceAndOnlyAcceptsTheSameRepetition() {
        val source = "F".repeat(Limits.NOTE)
        assertEquals(BigDecimal("1.25") to source, InternalCost.estimate(InternalEstimate("1.25", " $source ")))
        invalid { InternalCost.estimate(InternalEstimate("1.25", source + "F")) }
        invalid { InternalCost.estimate(InternalEstimate("1.25", "  ")) }
        assertEquals("F", InternalCost.estimate(InternalEstimate("1.25", "F")).second)
        invalid { InternalCost.estimate(InternalEstimate("1.234", "Ficha")) }
        // Auditoria N6: tetos de negócio na estimativa e no custo total; zero só sem consumo.
        InternalCost.estimate(InternalEstimate("1000000000", "Ficha"))
        invalid { InternalCost.estimate(InternalEstimate("1000000000.01", "Ficha")) }
        assertEquals("100000000000.00", InternalCost.total("100000000000").toString())
        invalid { InternalCost.total("100000000000.01") }
        val open = InternalCost(BigDecimal.ONE, "Ficha", null)
        assertTrue(open.finalizes(Money.ZERO))
        invalid { open.finalizes(Money.ZERO, consumed = true) }
        assertTrue(open.finalizes(Money.of(BigDecimal.ONE), consumed = true))

        val basis = InternalCost(BigDecimal("1.50"), "Ficha", null)
        basis.requireSameEstimate(BigDecimal("1.5"), "Ficha")
        assertThrows<DomainError.Conflict> { basis.requireSameEstimate(BigDecimal("1.5"), "Outra") }
        assertEquals(Money.of(BigDecimal("12.34")), InternalCost.total("12.34"))
        assertEquals("12.30", InternalCost.total("12.3").toString())
    }

    @Test fun valuationReportsEstimateFinalCostAndRemainder() {
        val valuation = InternalCost.value(InternalCost(BigDecimal("2.50"), "Ficha", Money.of(BigDecimal("100"))), 4, 1, emptyList())
        with(valuation) {
            assertEquals(listOf("2.50", "Ficha", "100.00", "25.00"), listOf(estimatedUnitCost, estimateSource, finalTotal, finalUnitCost))
            assertEquals(listOf("10.00", "90.00", "4", "100.00"), listOf(provisionalValue, adjustment, remainingQuantity, remainingValue))
        }
        assertEquals(4 to 1, valuation.received to valuation.lost)
        val unknown = InternalCost.value(null, 2, 0, emptyList())
        with(unknown) {
            assertEquals(
                listOf(null, null, null, null, "0.00", "0.00"),
                listOf(estimatedUnitCost, estimateSource, finalTotal, finalUnitCost, provisionalValue, lossValue),
            )
        }
    }
}
