package erp

import erp.costs.domain.ChannelFees
import erp.costs.domain.ChannelRates
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.MAX_CENTS
import erp.costs.domain.SaleOutcome
import erp.costs.domain.SalesChannels
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** O resultado de uma unidade vendida no canal: as contas que a tela de Custos mostrava calculando no front. */
@Tag("unit")
class SaleOutcomeTest {
    private val channel = ChannelSettings(
        "shopee",
        "Shopee",
        active = true,
        rates = ChannelRates(commission = 2000, fixed = 400, payment = 500, tax = 1100),
        ref = 2800,
    )

    private fun rates(change: ChannelRates.() -> ChannelRates) = channel.copy(rates = channel.rates.change())

    @Test fun feesNetAndMarginFollowThePrice() {
        assertEquals(SaleOutcome(ChannelFees(400, 400, 100, 220), total = 1120, net = 380, margin = 1900), channel.outcome(2000, 500))
    }

    @Test fun aMissingRateLeavesTotalNetAndMarginUnavailable() {
        assertEquals(
            SaleOutcome(ChannelFees(400, 400, null, 220), total = null, net = null, margin = null),
            rates { copy(payment = null) }.outcome(2000, 500),
        )
        assertEquals(SaleOutcome(ChannelFees(400, 400, 100, 220), total = 1120, net = null, margin = null), channel.outcome(2000, null))
    }

    @Test fun aZeroPriceHasNoMargin() {
        assertEquals(SaleOutcome(ChannelFees(0, 400, 0, 0), total = 400, net = -400, margin = null), channel.outcome(0, 0))
        assertEquals(10_000L, rates { copy(fixed = 0) }.outcome(1, 0).margin)
    }

    @Test fun theProductFixedFeeReplacesTheChannelOne() {
        assertEquals(250L, channel.copy(fixedOverride = 250).outcome(2000, 500).fees.fixed)
        assertEquals(0L, channel.copy(fixedOverride = 0).outcome(2000, 500).fees.fixed)
    }

    @Test fun feesAndMarginRoundHalfAwayFromZero() {
        val free = ChannelSettings("site", "Site próprio", rates = ChannelRates(commission = 5000, fixed = 0, payment = 0, tax = 0))
        assertEquals(1L, free.outcome(1, null).fees.commission)
        val noFees = free.copy(rates = ChannelRates(0, 0, 0, 0))
        assertEquals(-6667L, noFees.outcome(3, 5).margin)
        assertEquals(6667L, noFees.outcome(3, 1).margin)
    }

    @Test fun priceAndCostStayWithinTheUnitPriceCap() {
        assertEquals(MAX_CENTS / 5, channel.outcome(MAX_CENTS, MAX_CENTS).fees.commission)
        listOf(-1L to null, MAX_CENTS + 1 to null, 2000L to -1L, 2000L to MAX_CENTS + 1).forEach { (price, direct) ->
            assertThrows<DomainError.Invalid> { channel.outcome(price, direct) }
        }
    }

    @Test fun whoDoesNotSeeTheChannelRatesGetsNoFees() {
        val hidden = channel.visibleTo(CostFields(costs = true, prices = true, margin = false)).outcome(2000, 500)
        assertEquals(SaleOutcome(ChannelFees(null, null, null, null), total = null, net = null, margin = null), hidden)
    }

    @Test fun anUnknownChannelIsNotFound() {
        assertEquals(channel, SalesChannels.pick(listOf(channel), "shopee"))
        assertThrows<DomainError.NotFound> { SalesChannels.pick(listOf(channel), "ml") }
    }
}
