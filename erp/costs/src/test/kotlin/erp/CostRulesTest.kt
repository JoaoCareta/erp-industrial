package erp

import erp.costs.api.SaleTerms
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelRates
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.CostLine
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InternalCost
import erp.costs.domain.InternalEstimate
import erp.costs.domain.ListingChange
import erp.costs.domain.LotUse
import erp.costs.domain.MAX_CENTS
import erp.costs.domain.Quote
import erp.costs.domain.RatesChange
import erp.costs.domain.Replacement
import erp.costs.domain.RoutedMaterial
import erp.costs.domain.SalesChannels
import erp.costs.domain.StageCost
import erp.costs.domain.StageRate
import erp.production.api.BoardAmount
import erp.production.api.ProtectedField
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Caps
import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.kernel.TYPED_DECIMALS_REFUSAL
import erp.shared.kernel.UnitCost
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Simulação de preço do kit e estimativa do custo interno, sem banco. */
@Tag("unit")
class CostRulesTest {
    private fun id() = UUID.randomUUID()
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()
    private val custom = "0f8fad5b-d9cb-469f-a165-70867728950e"
    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)
    private val mdf = RoutedMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "PL", Quantity.of(BigDecimal("0.5")))
    private val glue = RoutedMaterial(UUID.randomUUID(), "Cola", UUID.randomUUID(), "g", Quantity.of(BigDecimal("0.25")))
    private fun price(line: RoutedMaterial, text: String) =
        line.materialId to UnitPrice(UnitCost.of(text.toBigDecimal()), checkNotNull(line.unitId))
    private val prices = mapOf(price(mdf, "10"), price(glue, "4"))
    private val minutes = mapOf("Corte" to Quantity.of(BigDecimal("3")), "Pintura" to Quantity.of(BigDecimal("1.5")))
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

    private fun reais(text: String) = Money.of(text.toBigDecimal())

    private fun percent(points: Long) = Replacement(BasisPoints(points))

    /** Revalidação da V12: o histórico grava a alteração do canal e do preço em campos, sem o objeto do Kotlin; a tela põe R$ e %. */
    @Test fun channelAndPriceChangesAreAuditedAsFields() {
        val rates = RatesChange(commission = percent(1234), payment = percent(355), tax = Replacement(null))
        assertEquals(
            "channel=Loja;active=true;commission=1234;payment=355;tax=",
            ChannelChange(active = true, rates = rates).audited("Loja"),
        )
        assertEquals("channel=Loja;name=Loja Centro", ChannelChange(name = "Loja Centro").audited("Loja"))
        // Terceiro dia, T1-15: o preço no canal e o preço base dizem o valor anterior, vazio no lado sem valor.
        val shopee = ChannelSettings("shopee", "Shopee", fixedOverride = 300)
        assertEquals(
            "product=Kit Vila;channel=Shopee;ref= → 2990;fixedOverride=300 → ",
            ListingChange(Replacement(2990), Replacement(null)).audited("Kit Vila", shopee),
        )
        assertEquals("product=Kit Vila;channel=Shopee;ref= → 2990", ListingChange(Replacement(2990)).audited("Kit Vila", shopee))
        assertEquals("product=Kit Vila;price= → 2990", SalesChannels.auditedBasePrice("Kit Vila", null, 2990))
        assertEquals("product=Kit Vila;price=2990 → ", SalesChannels.auditedBasePrice("Kit Vila", 2990, null))
    }

    /** O excedente do produto intermediário aprovado na conferência é unidade boa: o mesmo total da OS se divide por mais unidades. */
    @Test fun approvedExcessLowersTheFinalUnitCost() {
        val basis = InternalCost(BigDecimal("1.00"), "Ficha", Money.of(BigDecimal("105")))
        assertEquals(reais("1.05"), InternalCost.value(basis, 100, 0, emptyList()).finalUnitCost)
        assertEquals(reais("1.00"), InternalCost.value(basis, 105, 0, emptyList()).finalUnitCost)
    }

    /** Volta ao 10/10, 9.4: o custo unitário chega tipado de Compras e do Estoque; a compra vale antes do inventário inicial. */
    @Test fun priceDividesDirectCostPlusFeeByWhatTheChannelLeaves() {
        assertEquals(
            Quote(
                listOf(
                    CostLine("MDF", "0.5", "PL", reais("10.00"), reais("5.00")),
                    CostLine("Cola", "0.25", "g", reais("4.00"), reais("1.00")),
                ),
                listOf(StageCost("Corte", "3", "60", reais("3.00")), StageCost("Pintura", "1.5", "40", reais("1.00"))),
                "average", reais("1.00"), "Loja", reais("6.00"), reais("4.00"), reais("11.00"), reais("15.00"),
            ),
            quote(),
        )
        assertEquals(reais("120000.00"), quote(shop.copy(commission = "50", tax = "25", margin = "24.99")).price)
        assertEquals(" x ", quote(shop.copy(channel = " x ")).channel)
        quote(shop.copy(channel = "x".repeat(120)))
    }

    @Test fun quoteTravelsWithEachMaterialLineAndStageCost() {
        assertEquals(
            """{"materials":[{"name":"MDF","quantity":"0.5","unit":"PL","unitCost":"10.00","amount":"5.00","calculated":false},""" +
                """{"name":"Cola","quantity":"0.25","unit":"g","unitCost":"4.00","amount":"1.00","calculated":false}],""" +
                """"stages":[{"name":"Corte","minutes":"3","rate":"60","amount":"3.00"},""" +
                """{"name":"Pintura","minutes":"1.5","rate":"40","amount":"1.00"}],""" +
                """"method":"average","external":"1.00","channel":"Loja","materialTotal":"6.00","labor":"4.00","direct":"11.00",""" +
                """"price":"15.00","missing":[]}""",
            json.writeValueAsString(quote()),
        )
    }

    @Test fun legacyAccountsSeeEveryFieldAndManagedOnesOnlyTheirGrants() {
        fun scope(legacy: Boolean) = erp.access.api.RecordScope(erp.shared.kernel.GroupId("g"), true, emptySet(), legacy) { field, _ ->
            field == "costs.data.prices"
        }
        assertEquals(CostFields.ALL, CostFields.of(scope(legacy = true)))
        assertEquals(CostFields(costs = false, prices = true, margin = false), CostFields.of(scope(legacy = false)))
        assertEquals(CostFields(costs = false, prices = true, margin = false), CostFields.informed(scope(legacy = false)))
        assertNull(CostFields.informed(scope(legacy = true)))
        assertEquals(7L, CostFields(costs = false, prices = true, margin = false).price(7L))
        assertNull(CostFields(costs = true, prices = false, margin = true).price(7L))
    }

    /** Volta ao 10/10, 4.10: o quadro mostra a estimativa da OS e, de cada canal, a referência e a comissão gravadas. */
    @Test fun theBoardShowsTheEstimateAndTheStoredChannelTerms() {
        assertEquals(
            BoardAmount(ProtectedField.COSTS, Shown.Label.EstimatedCost, Shown.Reais(Money.of(BigDecimal("12.50")))),
            SalesChannels.estimatedCost(BigDecimal("12.50")),
        )
        val reference = BoardAmount(ProtectedField.PRICES, Shown.Label.ReferencePrice("Loja"), Shown.Reais(Money.of(BigDecimal("19.90"))))
        val commission = BoardAmount(ProtectedField.MARGIN, Shown.Label.Commission("Loja"), Shown.Percent(BigDecimal("12.50")))
        assertEquals(listOf(reference, commission), SalesChannels.boardTerms("Loja", BigDecimal("1990"), BigDecimal("1250")))
        assertEquals(listOf(reference), SalesChannels.boardTerms("Loja", BigDecimal("1990"), null))
        assertEquals(listOf(commission), SalesChannels.boardTerms("Loja", null, BigDecimal("1250")))
        assertEquals(emptyList<BoardAmount>(), SalesChannels.boardTerms("Loja", null, null))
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
        assertEquals(reais("11.00") to null, noMargin.direct to noMargin.price)
        assertEquals(null, quote(visible = CostFields(costs = true, prices = false, margin = true)).price)
    }

    @Test fun withoutChannelTheSimulationIsOnlyIndustrial() {
        val industrial = shop.copy(channel = null, commission = null, tax = null, margin = null, fixedFee = "0")
        assertEquals("" to null, quote(industrial).let { it.channel to it.price })
        assertEquals(reais("11.00"), quote(industrial).direct)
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

    /** ADR 0016: comissão, imposto e margem digitados têm no máximo duas casas, com a recusa única do kernel. */
    @Test fun channelPercentagesTakeUpToTwoDecimals() {
        quote(shop.copy(commission = "1.12", tax = "0.01", margin = "0"))
        val format = "Informe valores com até duas casas decimais"
        val cases = listOf("1.125" to TYPED_DECIMALS_REFUSAL) + listOf("-1", "1,5", "", "1e2").map { it to format }
        for ((wrong, message) in cases) {
            assertEquals(message, invalid { quote(shop.copy(commission = wrong)) }.message, wrong)
            assertEquals(message, invalid { quote(shop.copy(tax = wrong)) }.message, wrong)
            assertEquals(message, invalid { quote(shop.copy(margin = wrong)) }.message, wrong)
        }
    }

    @Test fun internalEstimateKeepsTheTrimmedSourceAndOnlyAcceptsTheSameRepetition() {
        val source = "F".repeat(Limits.NOTE)
        assertEquals(BigDecimal("1.25") to source, InternalCost.estimate(InternalEstimate("1.25", " $source ")))
        invalid { InternalCost.estimate(InternalEstimate("1.25", source + "F")) }
        invalid { InternalCost.estimate(InternalEstimate("1.25", "  ")) }
        assertEquals("F", InternalCost.estimate(InternalEstimate("1.25", "F")).second)
        assertEquals(
            "Informe um custo provisório em reais com até duas casas decimais, até R$ 1 bilhão",
            invalid { InternalCost.estimate(InternalEstimate("1.234", "Ficha")) }.message,
        )
        // Auditoria N6: tetos de negócio na estimativa e no custo total; zero só sem consumo.
        InternalCost.estimate(InternalEstimate("1000000000", "Ficha"))
        invalid { InternalCost.estimate(InternalEstimate("1000000000.01", "Ficha")) }
        val open = InternalCost(BigDecimal.ONE, "Ficha", null)
        assertTrue(open.finalizes(Money.ZERO))
        invalid { open.finalizes(Money.ZERO, consumed = true) }
        assertTrue(open.finalizes(Money.of(BigDecimal.ONE), consumed = true))

        val basis = InternalCost(BigDecimal("1.50"), "Ficha", null)
        basis.requireSameEstimate(BigDecimal("1.5"), "Ficha")
        assertThrows<DomainError.Conflict> { basis.requireSameEstimate(BigDecimal("1.5"), "Outra") }
    }

    @Test fun valuationReportsEstimateFinalCostAndRemainder() {
        val valuation = InternalCost.value(InternalCost(BigDecimal("2.50"), "Ficha", Money.of(BigDecimal("100"))), 4, 1, emptyList())
        with(valuation) {
            assertEquals(
                listOf(reais("2.50"), "Ficha", reais("100.00"), reais("25.00")),
                listOf(estimatedUnitCost, estimateSource, finalTotal, finalUnitCost),
            )
            assertEquals(
                listOf(reais("10.00"), reais("90.00"), "4", reais("100.00")),
                listOf(provisionalValue, adjustment, remainingQuantity, remainingValue),
            )
        }
        assertEquals(4 to 1, valuation.received to valuation.lost)
        val unknown = InternalCost.value(null, 2, 0, emptyList())
        with(unknown) {
            assertEquals(
                listOf(null, null, null, null, Money.ZERO, Money.ZERO),
                listOf(estimatedUnitCost, estimateSource, finalTotal, finalUnitCost, provisionalValue, lossValue),
            )
        }
    }

    /** Volta ao 10/10, 9.4: os valores da valoração são `Money` e saem no JSON com o mesmo texto de antes, duas casas. */
    @Test fun valuationTravelsWithTwoDecimalsInEveryAmount() {
        val use = LotUse(UUID(0, 1), 7, UUID(0, 2), UUID(0, 3), Quantity.of("3".toBigDecimal()))
        val closed = InternalCost.value(InternalCost("1.25".toBigDecimal(), "Ensaio", Money.of("11".toBigDecimal())), 10, 2, listOf(use))
        assertEquals(
            """{"estimatedUnitCost":"1.25","estimateSource":"Ensaio","finalTotal":"11.00","finalUnitCost":"1.10","received":10,""" +
                """"lost":2,"provisionalValue":"12.50","adjustment":"-1.50","remainingQuantity":"7","remainingValue":"7.70",""" +
                """"consumptions":[{"orderId":"00000000-0000-0000-0000-000000000001","orderNumber":7,""" +
                """"reportId":"00000000-0000-0000-0000-000000000002",""" +
                """"movementId":"00000000-0000-0000-0000-000000000003","quantity":"3","value":"3.30","adjustment":"-0.45"}],""" +
                """"lossValue":"0.00","suggestion":null}""",
            json.writeValueAsString(closed),
        )
        assertEquals(
            """{"estimatedUnitCost":null,"estimateSource":null,"finalTotal":null,"finalUnitCost":null,"received":0,"lost":0,""" +
                """"provisionalValue":"0.00","adjustment":"0.00","remainingQuantity":"0","remainingValue":"0.00","consumptions":[],""" +
                """"lossValue":"0.00","suggestion":null}""",
            json.writeValueAsString(InternalCost.value(null, 0, 0, emptyList())),
        )
    }

    @Test fun internalCostSpreadsTheFinalTotalOverApprovedUnits() {
        val basis = InternalCost("1.25".toBigDecimal(), "Ensaio", null)
        val uses = listOf(LotUse(id(), 1, id(), id(), Quantity.of("3".toBigDecimal())))
        val provisional = InternalCost.value(basis, 10, 2, uses)
        assertEquals(reais("12.50"), provisional.provisionalValue)
        assertEquals(reais("3.75"), provisional.consumptions.single().value)
        assertEquals("3", provisional.consumptions.single().quantity)
        assertEquals(reais("8.75"), provisional.remainingValue)

        val closed = InternalCost.value(basis.copy(total = Money.of("20".toBigDecimal())), 10, 2, uses)
        assertEquals(reais("2.00"), closed.finalUnitCost)
        assertEquals(reais("6.00"), closed.consumptions.single().value)
        assertEquals(reais("2.25"), closed.consumptions.single().adjustment)
        assertEquals(Money.ZERO, closed.lossValue)
        assertEquals(reais("20.00"), InternalCost.value(basis.copy(total = Money.of("20".toBigDecimal())), 0, 4, emptyList()).lossValue)

        assertTrue(basis.finalizes(Money.of(BigDecimal.TEN)))
        assertFalse(basis.copy(total = Money.of(BigDecimal.TEN)).finalizes(Money.of("10.0".toBigDecimal())))
        assertThrows<DomainError.Conflict> { basis.copy(total = Money.of(BigDecimal.TEN)).finalizes(Money.of(BigDecimal.ONE)) }
        assertThrows<DomainError.Conflict> { basis.requireSameEstimate("1.26".toBigDecimal(), "Ensaio") }
    }

    @Test fun quoteLeavesThePriceOpenWithoutPurchasesAndRejectsFullDeductions() {
        val material = RoutedMaterial(id(), "MDF", id(), "PL", Quantity.of("0.5".toBigDecimal()))
        val estimate = Estimate("average", listOf(StageRate("Corte", rate = "60")), "1", "Loja", "10", "5", "5")
        val minutes = mapOf("Corte" to Quantity.of("3".toBigDecimal()))
        val open = CostSimulation.quote(listOf(material), listOf("Corte"), minutes, estimate, emptyMap(), CostFields.ALL)
        assertNull(open.price)
        assertEquals(reais("3.00"), open.labor)
        val priced = CostSimulation.quote(
            listOf(material),
            listOf("Corte"),
            minutes,
            estimate,
            mapOf(price(material, "10")),
            CostFields.ALL,
        )
        assertEquals(reais("9.00"), priced.direct)
        assertEquals(reais("11.25"), priced.price)
        assertThrows<DomainError.Invalid> {
            CostSimulation.quote(listOf(material), listOf("Corte", "Pintura"), minutes, estimate, emptyMap(), CostFields.ALL)
        }
        val full = assertThrows<DomainError.Invalid> {
            CostSimulation.quote(listOf(material), listOf("Corte"), minutes, estimate.copy(margin = "90"), emptyMap(), CostFields.ALL)
        }
        assertEquals("As deduções do canal devem ficar abaixo de 100%", full.message)
        assertThrows<DomainError.Invalid> {
            CostSimulation.quote(listOf(material), listOf("Corte"), minutes, estimate.copy(margin = "85"), emptyMap(), CostFields.ALL)
        }
    }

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

    /** Volta ao 10/10, 4.7: só o canal habilitado vende; o inicial ainda sem linha gravada nasce desabilitado. */
    @Test fun onlyAnEnabledChannelSells() {
        assertEquals("Feira", SalesChannels.sellingName(custom, "Feira" to true))
        assertEquals("Shopee BR", SalesChannels.sellingName("shopee", "Shopee BR" to true))
        assertEquals("Canal de venda desabilitado", invalid { SalesChannels.sellingName("shopee", null) }.message)
        invalid { SalesChannels.sellingName("ml", "Mercado Livre" to false) }
        assertEquals("Canal não encontrado", assertThrows<DomainError.NotFound> { SalesChannels.sellingName(custom, null) }.message)
    }

    /** Volta ao 10/10, 4.7: o preço base é positivo, em centavos, até o teto; nulo apaga. */
    @Test fun aBasePriceIsPositiveUpToTheCap() {
        for (cents in listOf(null, 1L, MAX_CENTS)) SalesChannels.requireBasePrice(cents)
        for (cents in listOf(0L, -1L, MAX_CENTS + 1)) {
            val refused = invalid { SalesChannels.requireBasePrice(cents) }
            assertEquals("Informe um preço base positivo com até duas casas decimais", refused.message)
        }
    }

    /** Volta ao 10/10, 3.13: o produto leva o próprio anúncio sobre os canais da fábrica; sem referência, vale o preço base. */
    @Test fun aProductListingOverridesThePlantChannelAndTheBasePriceFillsTheGap() {
        val rates = ChannelRates(commission = BasisPoints(1500), fixed = 400)
        val plant = listOf(ChannelSettings("ml", "Mercado Livre", true, rates), ChannelSettings(custom, "Feira", true))
        val listed = listOf(ChannelSettings("ml", "Mercado Livre", true, rates, ref = 5300, fixedOverride = 250))
        val (ml, fair) = SalesChannels.listing(plant, listed)
        assertEquals(
            SaleTerms("ml", "Mercado Livre", Money.ofCents(5300), BasisPoints(1500), Money.ofCents(250), null, null),
            ml.terms(3590),
        )
        assertEquals(SaleTerms(custom, "Feira", Money.ofCents(3590), null, null, null, null), fair.terms(3590))
        assertNull(fair.terms(null).price)
        assertEquals(Money.ofCents(400), plant.first().terms(null).fixed)
    }

    @Test fun channelChangesValidateNameAndRatesBeforeSaving() {
        val kept = ChannelRates(commission = BasisPoints(1400), fixed = 300)
        val stored = listOf(ChannelSettings("shopee", "Shopee", true, kept))
        val renamed = SalesChannels.change("shopee", stored, ChannelChange(name = " Shopee BR "))
        assertEquals(ChannelSettings("shopee", "Shopee BR", true, kept), renamed)

        val rates = RatesChange(commission = Replacement(null), payment = percent(10_000), tax = percent(0))
        val changed = SalesChannels.change("shopee", stored, ChannelChange(active = false, rates = rates))
        val full = ChannelRates(null, 300, BasisPoints(10_000), BasisPoints(0))
        assertEquals(ChannelSettings("shopee", "Shopee", false, full), changed)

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
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(commission = percent(10_001)))) }
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(tax = percent(-1)))) }
        // Auditoria N7: comissão, pagamento e imposto somados não passam de 100%.
        val whole = RatesChange(commission = percent(5_000), payment = percent(3_000), tax = percent(2_000))
        SalesChannels.change("shopee", stored, ChannelChange(rates = whole))
        val over = invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = whole.copy(tax = percent(2_001)))) }
        assertEquals("Comissão, pagamento e imposto somam no máximo 100%", over.message)
        conflict { SalesChannels.change(custom, stored, ChannelChange(name = "Sho\u200Bpee")) }
        invalid { SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(fixed = Replacement(MAX_CENTS + 1)))) }
        val ceiling = SalesChannels.change("shopee", stored, ChannelChange(rates = RatesChange(fixed = Replacement(Caps.UNIT_PRICE_CENTS))))
        assertEquals(Caps.UNIT_PRICE_CENTS, ceiling.rates.fixed)
    }

    @Test fun listingKeepsAbsentFieldsAndHidesWhatTheReaderCannotSee() {
        val rates = ChannelRates(BasisPoints(1200), 500, BasisPoints(300), BasisPoints(600))
        val channel = ChannelSettings("ml", "Mercado Livre", true, rates, ref = 4990, fixedOverride = 200)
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

    /** Volta ao 10/10, 4.10: a conferência, o encerramento e a correção exigem a estimativa, e a OS encerrada não muda. */
    @Test fun theEstimateComesFirstAndAClosedOrderKeepsIt() {
        fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block).message
        val cost = InternalCost(BigDecimal("2.50"), "Ensaio", null)
        InternalCost.beforeReceipt(cost)
        assertEquals("Registre a estimativa de custo e sua origem antes da conferência", conflict { InternalCost.beforeReceipt(null) })
        assertEquals(cost, InternalCost.beforeClosing(cost))
        assertEquals("Registre a estimativa antes de encerrar esta OS", conflict { InternalCost.beforeClosing(null) })
        assertEquals(cost, InternalCost.beforeCorrection(cost))
        assertEquals("Registre a estimativa antes de corrigi-la", conflict { InternalCost.beforeCorrection(null) })
        InternalCost.requireOpen(null)
        assertEquals("A OS está encerrada", conflict { InternalCost.requireOpen(Instant.EPOCH) })
    }
}
