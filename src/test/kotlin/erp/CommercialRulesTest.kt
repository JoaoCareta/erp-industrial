package erp

import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelRates
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.ListingChange
import erp.costs.domain.MAX_CENTS
import erp.costs.domain.RatesChange
import erp.costs.domain.Replacement
import erp.costs.domain.SalesChannels
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.sales.domain.SaleStatus
import erp.sales.domain.requireSameDispatch
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.UUID

/** Canais de venda (Custos) e vendas, sem banco. */
@Tag("unit")
class CommercialRulesTest {
    private val day = LocalDate.parse("2026-11-20")
    private val custom = "0f8fad5b-d9cb-469f-a165-70867728950e"

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    @Test fun storedChannelsReplaceDefaultsInPlaceAndCustomOnesFollow() {
        val shopee = ChannelSettings("shopee", "Shopee BR", active = true)
        val own = ChannelSettings(custom, "Feira")
        val merged = SalesChannels.merge(listOf(own, shopee))
        assertEquals(SalesChannels.DEFAULTS.keys.toList() + custom, merged.map { it.id })
        assertEquals(shopee, merged.first())
        assertFalse(merged[1].active)
        assertEquals("sao joao", SalesChannels.nameKey("São JOÃO"))
        SalesChannels.requireValidId("ml")
        SalesChannels.requireValidId(custom)
        invalid { SalesChannels.requireValidId("amazon") }
        invalid { SalesChannels.requireValidId(custom.uppercase()) }
    }

    @Test fun channelChangesValidateNameAndRatesBeforeSaving() {
        val stored = listOf(ChannelSettings("shopee", "Shopee", true, ChannelRates(commission = 1400, fixed = 300)))
        val renamed = SalesChannels.change("shopee", stored, ChannelChange(name = " Shopee BR "))
        assertEquals(ChannelSettings("shopee", "Shopee BR", true, ChannelRates(commission = 1400, fixed = 300)), renamed)

        val rates = RatesChange(commission = Replacement(null), payment = Replacement(10_000), tax = Replacement(0))
        val changed = SalesChannels.change("shopee", stored, ChannelChange(active = false, rates = rates))
        assertEquals(ChannelSettings("shopee", "Shopee", false, ChannelRates(null, 300, 10_000, 0)), changed)

        val created = SalesChannels.change(custom, stored, ChannelChange(name = "Feira"))
        assertEquals(ChannelSettings(custom, "Feira"), created)
        invalid { SalesChannels.change(custom, stored, ChannelChange()) }
        invalid { SalesChannels.change(custom, stored, ChannelChange(name = "  ")) }
        fun named(size: Int) = SalesChannels.change(custom, stored, ChannelChange(name = "F".repeat(size))).name.length
        for (size in listOf(1, 70)) assertEquals(size, named(size))
        invalid { named(71) }
        invalid { SalesChannels.change(custom, stored, ChannelChange(name = "N".repeat(71))) }
        SalesChannels.change(custom, stored, ChannelChange(name = "N".repeat(70)))
        conflict { SalesChannels.change(custom, stored, ChannelChange(name = "shopée")) }
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(commission = Replacement(10_001)))) }
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(tax = Replacement(-1)))) }
        // Auditoria N7: comissão, pagamento e imposto somados não passam de 100%.
        val full = RatesChange(commission = Replacement(5_000), payment = Replacement(3_000), tax = Replacement(2_000))
        SalesChannels.change("shopee", stored, ChannelChange(rates = full))
        val over = invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = full.copy(tax = Replacement(2_001)))) }
        assertEquals("Comissão, pagamento e imposto somam no máximo 100%", over.message)
        conflict { SalesChannels.change(custom, stored, ChannelChange(name = "Sho\u200Bpee")) }
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(fixed = Replacement(MAX_CENTS + 1)))) }
    }

    @Test fun listingKeepsAbsentFieldsAndHidesWhatTheReaderCannotSee() {
        val channel = ChannelSettings("ml", "Mercado Livre", true, ChannelRates(1200, 500, 300, 600), ref = 4990, fixedOverride = 200)
        assertEquals(channel, channel.withListing(ListingChange()))
        assertEquals(channel.copy(ref = null), channel.withListing(ListingChange(ref = Replacement(null))))
        assertEquals(channel.copy(fixedOverride = 0), channel.withListing(ListingChange(fixedOverride = Replacement(0))))
        invalid { channel.withListing(ListingChange(ref = Replacement(0))) }
        invalid { channel.withListing(ListingChange(fixedOverride = Replacement(-1))) }

        assertEquals(channel, channel.visibleTo(CostFields.ALL))
        val noPrices = channel.visibleTo(CostFields(costs = true, prices = false, margin = true))
        assertNull(noPrices.ref)
        assertEquals(channel.rates, noPrices.rates)
        val noMargin = channel.visibleTo(CostFields(costs = true, prices = true, margin = false))
        assertEquals(ChannelRates(), noMargin.rates)
        assertNull(noMargin.fixedOverride)
        assertEquals(4990L, noMargin.ref)
    }

    @Test fun saleNormalizesPricesAndKeepsTheChannelSnapshot() {
        val product = UUID.randomUUID()
        val sale = Sale.confirm(UUID.randomUUID(), product, day, " Loja ", 10, "12.5", "ml")
        assertEquals("Loja", sale.channel)
        assertEquals("12.50", sale.unitPrice.toString())
        assertNull(sale.referencePrice)
        assertEquals(Money.of("125".toBigDecimal()), sale.total)
        assertNull(sale.withoutPrices().total)
        assertNull(sale.withoutPrices().referencePrice)
        invalid { Sale.confirm(sale.id, product, day, " ", 1, "1", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "C".repeat(121), 1, "1", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "1.234", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "-1", "ml") }
        invalid { Sale.confirm(sale.id, product, day, "Loja", 1, "1000000000.01", "ml") }
        Sale.confirm(sale.id, product, day, "Loja", 1, "1000000000", "ml")

        // Auditoria 1.7: a referência vem de Custos pelo canal; a repetição conserva a referência gravada.
        val viaChannel = Sale.confirm(sale.id, product, day, "-", 1, "1", channelId = "ml")
        val fresh = viaChannel.ofChannel(null, { SalesChannels.DEFAULTS.getValue(it) }) { "15".toBigDecimal() }
        assertEquals("Mercado Livre", fresh.channel)
        assertEquals("15.00", fresh.referencePrice.toString())
        assertNull(viaChannel.ofChannel(null, { "ML" }) { null }.referencePrice)
        val replay = viaChannel.ofChannel(viaChannel.copy(channel = "ML antigo"), { error("não consulta") }) { error("não consulta") }
        assertEquals("ML antigo", replay.channel)
        assertNull(replay.referencePrice)
    }

    @Test fun aSaleAlwaysComesFromARegisteredChannel() {
        for (missing in listOf(null, "", " ")) {
            val error = invalid { Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 1, "1", missing) }
            assertEquals("Escolha um canal de venda cadastrado", error.message, missing.toString())
        }
        assertEquals("ml", Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 1, "1", "ml").channelId)
    }

    @Test fun saleKeyRepeatsOnlyWithTheSameConfirmation() {
        val sale = Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 10, "12.50", "ml")
        sale.copy(status = SaleStatus.SHIPPED, shipped = 10, adjusted = 1, inspected = 1).requireSameAs(sale)
        sale.requireSameAs(Sale.confirm(sale.id, sale.productId, day, "Loja", 10, "12.5", "ml"))
        conflict { sale.requireSameAs(sale.copy(quantity = 9)) }
        conflict { sale.requireSameAs(sale.copy(unitPrice = Money.of("12.51".toBigDecimal()))) }
    }

    @Test fun dispatchAndCancellationFollowTheSaleState() {
        val sale = Sale.confirm(UUID.randomUUID(), UUID.randomUUID(), day, "Loja", 10, "1", "ml").copy(shipped = 4)
        sale.requireDispatchable(day, 6)
        conflict { sale.requireDispatchable(day, 7) }
        conflict { sale.requireDispatchable(day.minusDays(1), 1) }
        conflict { sale.copy(status = SaleStatus.CANCELLED).requireDispatchable(day, 1) }

        val open = sale.copy(shipped = 0)
        assertTrue(open.cancels(day, null))
        conflict { open.cancels(day.minusDays(1), null) }
        conflict { sale.cancels(day, null) }
        val cancelled = open.copy(status = SaleStatus.CANCELLED)
        assertFalse(cancelled.cancels(day.plusDays(1), day.plusDays(1)))
        conflict { cancelled.cancels(day.plusDays(2), day.plusDays(1)) }

        val shipment = SaleDispatch(UUID.randomUUID(), day, 5, 0, 0)
        requireSameDispatch(shipment, day, 5)
        conflict { requireSameDispatch(shipment, day, 4) }
        conflict { requireSameDispatch(shipment, day.plusDays(1), 5) }
    }

    @Test fun returnsStayWithinWhatEachShipmentDelivered() {
        val shipment = SaleDispatch(UUID.randomUUID(), day, 5, adjusted = 2, inspected = 4)
        val adjustment = ReturnRecord(ReturnKind.ADJUSTMENT, day, 3, 0, "Desconto")
        for (size in listOf(1, 500)) assertEquals(size, adjustment.copy(reason = "m".repeat(size)).reason.length)
        for (size in listOf(0, 501)) invalid { adjustment.copy(reason = "m".repeat(size)) }
        assertTrue(adjustment.accepts(shipment, null))
        conflict { adjustment.copy(quantity = 4).accepts(shipment, null) }
        conflict { adjustment.copy(date = day.minusDays(1)).accepts(shipment, null) }
        assertFalse(adjustment.accepts(shipment, adjustment))
        conflict { adjustment.accepts(shipment, adjustment.copy(reason = "Outro")) }

        val inspection = ReturnRecord(ReturnKind.INSPECTION, day, 1, 1, "Quebrado")
        assertTrue(inspection.accepts(shipment, null))
        conflict { inspection.copy(quantity = 2, damaged = 0).accepts(shipment, null) }
        assertEquals(0, inspection.good)
        assertEquals(2, ReturnRecord(ReturnKind.INSPECTION, day, 3, 1, "Ok").good)
        invalid { ReturnRecord(ReturnKind.ADJUSTMENT, day, 1, 0, "") }
        invalid { ReturnRecord(ReturnKind.ADJUSTMENT, day, 1, 0, "m".repeat(501)) }
    }

    /** Bons e avariados somam em Long: a soma que passa de Int.MAX_VALUE é recusada em vez de virar negativa. */
    @Test fun inspectionRejectsTotalsOutsideTheIntRange() {
        assertEquals(Int.MAX_VALUE, ReturnRecord.inspection(day, Int.MAX_VALUE - 1, 1, "Teto").quantity)
        invalid { ReturnRecord.inspection(day, Int.MAX_VALUE, 1, "Estouro") }
        invalid { ReturnRecord.inspection(day, 0, 0, "Vazia") }
    }
}
