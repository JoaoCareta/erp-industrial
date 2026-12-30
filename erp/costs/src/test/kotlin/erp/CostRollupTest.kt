package erp

import erp.costs.domain.CostFields
import erp.costs.domain.CostGap
import erp.costs.domain.CostLine
import erp.costs.domain.CostRollup
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InputCost
import erp.costs.domain.MissingCost
import erp.costs.domain.RoutedMaterial
import erp.costs.domain.StageLabor
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Composição, Fase 2: o custo por unidade do produto intermediário sai da ficha publicada, dos preços em uso e do R$/hora das etapas. */
@Tag("unit")
class CostRollupTest {
    private val raw = CompositionInput(UUID.randomUUID(), "MDF", "Placa MDF crua 2,5 mm", UUID.randomUUID(), "PL", quantity("1"))
    private val paint = CompositionInput(UUID.randomUUID(), "TB", "Tinta branca", UUID.randomUUID(), "L", quantity("0.15"))
    private val prices = mapOf(price(raw, "39.60"), price(paint, "30.00"))

    private fun quantity(text: String) = Quantity.of(text.toBigDecimal())

    /** O preço em uso do material de [line], na unidade da ficha. */
    private fun price(line: CompositionInput, text: String) =
        line.materialId to UnitPrice(UnitCost.of(text.toBigDecimal()), checkNotNull(line.unitId))

    private fun money(text: String) = Money.of(text.toBigDecimal())

    /** A placa branca pintada do plano: 1 PL de placa crua e 0,15 L de tinta, com [minutes] de pintura por placa. */
    private fun plate(minutes: String = "0") =
        ItemComposition(UUID.randomUUID(), 3, listOf(raw, paint), mapOf("Pintura" to quantity(minutes)))

    @Test fun thePaintedPlateCostsFortyFourReaisAndTenCents() {
        val composition = plate()
        val cost = CostRollup.of(composition, PriceMethod.LAST, prices, emptyMap())
        assertEquals(composition.itemId, cost.itemId)
        assertEquals(3, cost.version)
        assertEquals(PriceMethod.LAST, cost.method)
        assertEquals(
            listOf(
                InputCost(raw.materialId, "MDF", "Placa MDF crua 2,5 mm", "PL", quantity("1"), money("39.60"), money("39.60")),
                InputCost(paint.materialId, "TB", "Tinta branca", "L", quantity("0.15"), money("30.00"), money("4.50")),
            ),
            cost.inputs,
        )
        // Etapa sem minutos não custa nada e não pede R$/hora.
        assertEquals(listOf(StageLabor("Pintura", quantity("0"), null, Money.ZERO)), cost.stages)
        assertEquals(money("44.10"), cost.materials)
        assertEquals(Money.ZERO, cost.labor)
        assertEquals(money("44.10"), cost.total)
        assertEquals(emptyList<MissingCost>(), cost.missing)
    }

    @Test fun laborIsTheMinutesAtTheStageRate() {
        val rates = mapOf("Pintura" to "30.00".toBigDecimal(), "Corte" to BigDecimal.TEN)
        val cost = CostRollup.of(plate("10"), PriceMethod.AVERAGE, prices, rates)
        assertEquals(listOf(StageLabor("Pintura", quantity("10"), money("30.00"), money("5.00"))), cost.stages)
        assertEquals(money("5.00"), cost.labor)
        assertEquals(money("49.10"), cost.total)
        assertEquals(PriceMethod.AVERAGE, cost.method)
    }

    @Test fun aMissingPriceLeavesTheCostIndeterminateNeverZero() {
        val cost = CostRollup.of(plate("10"), PriceMethod.LAST, prices - paint.materialId, mapOf("Pintura" to "30".toBigDecimal()))
        assertEquals(InputCost(paint.materialId, "TB", "Tinta branca", "L", quantity("0.15"), null, null), cost.inputs[1])
        assertEquals(money("39.60"), cost.inputs[0].amount)
        assertNull(cost.materials)
        assertEquals(money("5.00"), cost.labor)
        assertNull(cost.total)
        assertEquals(listOf(MissingCost(CostGap.PRICE, "Tinta branca")), cost.missing)
    }

    @Test fun aMissingRateLeavesTheCostIndeterminateNeverZero() {
        val cost = CostRollup.of(plate("10"), PriceMethod.LAST, prices, mapOf("Corte" to BigDecimal.TEN))
        assertEquals(listOf(StageLabor("Pintura", quantity("10"), null, null)), cost.stages)
        assertEquals(money("44.10"), cost.materials)
        assertNull(cost.labor)
        assertNull(cost.total)
        assertEquals(listOf(MissingCost(CostGap.RATE, "Pintura")), cost.missing)
        val nothing = CostRollup.of(plate("10"), PriceMethod.LAST, emptyMap(), emptyMap())
        val all = listOf(MissingCost(CostGap.PRICE, raw.name), MissingCost(CostGap.PRICE, paint.name), MissingCost(CostGap.RATE, "Pintura"))
        assertEquals(all, nothing.missing)
    }

    /** A tinta da ficha em KG com o preço em outra unidade (a compra antiga): sem conversão, o custo fica ausente e diz por quê. */
    @Test fun aPriceInAnotherUnitIsNoPrice() {
        val former = prices + (paint.materialId to UnitPrice(UnitCost.of("30".toBigDecimal()), UUID.randomUUID()))
        for (method in PriceMethod.entries) {
            val cost = CostRollup.of(plate(), method, former, emptyMap())
            assertEquals(listOf(money("39.60"), null), cost.inputs.map { it.amount })
            assertNull(cost.inputs[1].unitCost)
            assertNull(cost.materials)
            assertNull(cost.total)
            assertEquals(listOf(MissingCost(CostGap.UNIT, "Tinta branca")), cost.missing)
        }
        // O motivo sobe para a peça que leva a placa pintada.
        val painted = plate()
        val chalet = CostRollup.of(part(painted, 33), PriceMethod.LAST, former, emptyMap(), listOf(nested(painted, former)))
        assertNull(chalet.total)
        assertEquals(listOf(MissingCost(CostGap.UNIT, "Tinta branca")), chalet.missing)
    }

    /** A simulação do kit não soma o mesmo material de fichas em unidades diferentes: só a linha na unidade do preço tem valor. */
    @Test fun theSimulationKeepsEachUnitOfAMaterialApart() {
        val former = paint.copy(unitId = UUID.randomUUID(), unitCode = "KG")
        val (materials, minutes) = CostSimulation.routed(ItemComposition(UUID.randomUUID(), 1, listOf(paint, former), emptyMap()))
        val quote = CostSimulation.quote(
            materials,
            emptyList(),
            minutes,
            Estimate("last", emptyList(), "0"),
            prices,
            CostFields.ALL,
        )
        assertEquals(listOf("L" to money("4.50"), "KG" to null), quote.materials.map { it.unit to it.amount })
        assertNull(quote.direct)
        assertEquals(listOf(MissingCost(CostGap.UNIT, "Tinta branca")), quote.missing)
    }

    /** Cada linha mostra centavos, mas os subtotais e o total somam a precisão cheia e arredondam uma vez só (ADR 0008). */
    @Test fun theCostKeepsFullPrecisionUntilTheOutput() {
        val crumbs = (1..3).map { CompositionInput(UUID.randomUUID(), "M$it", "Miúdo $it", raw.unitId, "PL", quantity("0.001")) }
        val composition = ItemComposition(UUID.randomUUID(), 1, crumbs, mapOf("Lixa" to quantity("7"), "Pintura" to quantity("7")))
        val rates = mapOf("Lixa" to BigDecimal.TEN, "Pintura" to BigDecimal.TEN)
        val cost = CostRollup.of(composition, PriceMethod.LAST, crumbs.associate { price(it, "5") }, rates)
        assertEquals(List(3) { money("0.01") }, cost.inputs.map { it.amount })
        assertEquals(money("0.02"), cost.materials)
        assertEquals(List(2) { money("1.17") }, cost.stages.map { it.amount })
        assertEquals(money("2.33"), cost.labor)
        assertEquals(money("2.35"), cost.total)
        // O preço médio mostra 30,03, mas a linha usa 30,0349: 0,15 L dá 4,505235, que vira 4,51 (e não 4,50).
        val precise = CostRollup.of(plate(), PriceMethod.AVERAGE, prices + price(paint, "30.0349"), emptyMap())
        assertEquals(money("30.03"), precise.inputs[1].unitCost)
        assertEquals(money("4.51"), precise.inputs[1].amount)
        assertEquals(money("44.11"), precise.total)
    }

    /**
     * Correção 1 da Fase 2: na simulação do kit, o produto intermediário com ficha publicada vale o custo calculado dela, nunca o preço
     * de Compras (o digitado antes da ficha); o custo indeterminado deixa a linha sem preço e o que falta vai junto.
     */
    @Test fun theKitPricesAnIntermediateProductByItsCalculatedCost() {
        val composition = plate("10")
        val painted = RoutedMaterial(composition.itemId, "Placa branca pintada", raw.unitId, "PL", quantity("0.5"))
        val carton = CompositionInput(UUID.randomUUID(), "CX", "Caixa", UUID.randomUUID(), "CX", quantity("1"))
        val box = RoutedMaterial(carton.materialId, "Caixa", carton.unitId, "CX", quantity("1"))
        val typed = mapOf(price(raw.copy(materialId = painted.materialId), "44"), price(carton, "2"))
        fun quote(rates: Map<String, BigDecimal>) = CostSimulation.quote(
            listOf(painted, box),
            emptyList(),
            emptyMap(),
            Estimate("last", emptyList(), "0"),
            typed,
            CostFields.ALL,
            listOf(nested(composition, prices, rates)),
        )
        val priced = quote(mapOf("Pintura" to "30".toBigDecimal()))
        val calculated = CostLine("Placa branca pintada", "0.5", "PL", money("49.10"), money("24.55"), calculated = true)
        assertEquals(listOf(calculated, CostLine("Caixa", "1", "CX", money("2.00"), money("2.00"))), priced.materials)
        assertEquals(money("26.55"), priced.materialTotal)
        assertEquals(emptyList<MissingCost>(), priced.missing)
        val partial = quote(emptyMap())
        assertEquals(calculated.copy(unitCost = null, amount = null), partial.materials[0])
        assertNull(partial.materialTotal)
        assertEquals(listOf(MissingCost(CostGap.RATE, "Pintura")), partial.missing)
    }

    /** Peça do plano: a fração de placa pintada que cabe numa peça ([perPlate] peças por placa), com o corte sem minutos. */
    private fun part(painted: ItemComposition, perPlate: Int, vararg more: CompositionInput): ItemComposition {
        val share = BigDecimal.ONE.divide(perPlate.toBigDecimal(), MathContext.DECIMAL128)
        val board = CompositionInput(painted.itemId, "PBP", "Placa branca pintada", raw.unitId, "PL", Quantity.of(share))
        return ItemComposition(UUID.randomUUID(), 1, listOf(board) + more, mapOf("Corte Laser" to quantity("0")))
    }

    /**
     * Composição, 3.3: a peça sobe um nível. O produto intermediário entra pelo custo calculado da ficha dele e a matéria-prima pelo preço
     * em uso: com os preços do plano, o Chalé (33 por placa) custa R$ 1,34 e a Casinha (49 por placa), R$ 0,90.
     */
    @Test fun aPartCostsItsShareOfTheIntermediateProductAtTheCalculatedCost() {
        val painted = plate()
        fun total(perPlate: Int, paintPrice: String): Money? {
            val priced = prices + price(paint, paintPrice)
            val calculated = listOf(nested(painted, priced))
            return CostRollup.of(part(painted, perPlate), PriceMethod.LAST, priced, emptyMap(), calculated).total
        }
        assertEquals(listOf(money("1.34"), money("0.90")), listOf(total(33, "30.00"), total(49, "30.00")))
        // A tinta sobe para R$ 40,00 e as peças acompanham, sem republicar nenhuma ficha.
        assertEquals(listOf(money("1.38"), money("0.93")), listOf(total(33, "40.00"), total(49, "40.00")))
        val calculated = listOf(nested(painted, prices))
        val chalet = CostRollup.of(part(painted, 33), PriceMethod.LAST, prices, emptyMap(), calculated)
        val board = InputCost(painted.itemId, "PBP", "Placa branca pintada", "PL", quantity("0.030303"), money("44.10"), money("1.34"))
        assertEquals(listOf(board), chalet.inputs)
        assertEquals(listOf(StageLabor("Corte Laser", quantity("0"), null, Money.ZERO)), chalet.stages)
    }

    /** A matéria-prima solta na peça entra pelo preço em uso, ao lado do produto intermediário, e os minutos aparecem com seis casas. */
    @Test fun aRawMaterialOfThePartEntersAtItsPrice() {
        val painted = plate()
        val glue = CompositionInput(UUID.randomUUID(), "COLA", "Cola", UUID.randomUUID(), "G", quantity("0.5"))
        val cut = Quantity.of(57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128))
        val chalet = part(painted, 33, glue).copy(stageMinutes = mapOf("Corte Laser" to cut))
        val calculated = listOf(nested(painted, prices))
        val priced = prices + price(glue, "0.02")
        val cost = CostRollup.of(chalet, PriceMethod.LAST, priced, mapOf("Corte Laser" to "60".toBigDecimal()), calculated)
        assertEquals(InputCost(glue.materialId, "COLA", "Cola", "G", quantity("0.5"), money("0.02"), money("0.01")), cost.inputs[1])
        assertEquals(listOf(StageLabor("Corte Laser", quantity("0.863636"), money("60.00"), money("0.86"))), cost.stages)
        // 1,336364 + 0,01 + 0,863636 = 2,21: os totais somam a precisão cheia.
        assertEquals(money("1.35"), cost.materials)
        assertEquals(money("2.21"), cost.total)
    }

    /**
     * O produto intermediário com custo indeterminado deixa a peça sem preço para ele, nunca zero, e o que falta é o que falta no
     * produto intermediário (a tinta sem preço), sem repetir o que a peça também pede.
     */
    @Test fun anIndeterminateIntermediateProductLeavesThePartIndeterminate() {
        val painted = plate("10")
        val unpriced = prices - paint.materialId
        val calculated = listOf(nested(painted, unpriced))
        val chalet = part(painted, 33, paint)
        val cost = CostRollup.of(chalet, PriceMethod.LAST, unpriced, emptyMap(), calculated)
        assertEquals(listOf(null, null), cost.inputs.map { it.unitCost })
        assertNull(cost.materials)
        assertNull(cost.total)
        assertEquals(listOf(MissingCost(CostGap.PRICE, "Tinta branca"), MissingCost(CostGap.RATE, "Pintura")), cost.missing)
        // Sem ficha publicada (fora de calculated), o produto intermediário vale o preço de Compras, como a matéria-prima.
        val typed = CostRollup.of(part(painted, 33), PriceMethod.LAST, prices + price(chalet.inputs[0], "33.00"), emptyMap())
        assertEquals(money("1.00"), typed.total)
    }

    /** O custo calculado de [composition] para a conta do nível de cima: a peça ou o kit que leva o produto intermediário. */
    private fun nested(composition: ItemComposition, priced: Map<UUID, UnitPrice>, rates: Map<String, BigDecimal> = emptyMap()) =
        CostRollup.calculated(composition, priced, rates)

    /**
     * ADR 0008, correção 1 da Fase 3: o produto intermediário sobe para a peça e para o kit com a precisão cheia; só a saída arredonda. Com
     * a tinta a R$ 30,0349, a placa pintada custa 44,105235 (mostra R$ 44,11): dez placas dão R$ 441,05, e não 10 × 44,11.
     */
    @Test fun theIntermediateProductGoesUpWithFullPrecision() {
        val painted = plate()
        val priced = prices + price(paint, "30.0349")
        val calculated = listOf(nested(painted, priced))
        val board = CompositionInput(painted.itemId, "PBP", "Placa branca pintada", raw.unitId, "PL", quantity("10"))
        val house = ItemComposition(UUID.randomUUID(), 1, listOf(board), emptyMap())
        val part = CostRollup.of(house, PriceMethod.LAST, priced, emptyMap(), calculated)
        assertEquals(listOf(money("44.11")), part.inputs.map { it.unitCost })
        assertEquals(money("441.05"), part.total)
        val kit = CostSimulation.quote(
            listOf(RoutedMaterial(painted.itemId, "Placa branca pintada", raw.unitId, "PL", quantity("10"))),
            emptyList(),
            emptyMap(),
            Estimate("last", emptyList(), "0"),
            emptyMap(),
            CostFields.ALL,
            calculated,
        )
        assertEquals(money("441.05"), kit.materialTotal)
    }

    /** A placa verde: 1 placa branca pintada e 0,10 L de tinta verde, com 10 minutos de pintura. */
    private fun greenPlate(painted: ItemComposition): ItemComposition {
        val white = CompositionInput(painted.itemId, "PBP", "Placa branca pintada", raw.unitId, "PL", quantity("1"))
        return ItemComposition(UUID.randomUUID(), 1, listOf(white, green), mapOf("Pintura" to quantity("10")))
    }

    private val green = CompositionInput(UUID.randomUUID(), "TV", "Tinta verde", paint.unitId, "L", quantity("0.10"))

    /**
     * ADR 0027: o produto intermediário feito de outro produto intermediário soma todos os níveis. A placa branca custa R$ 49,10; a verde, 49,10 + 6,00
     * de tinta + 5,00 de pintura, R$ 60,10; e a peça de 33 por placa, R$ 1,82. As fichas chegam em qualquer ordem.
     */
    @Test fun anIntermediateProductMadeOfAnotherCostsEveryLevelBelow() {
        val white = plate("10")
        val painted = greenPlate(white)
        val priced = prices + price(green, "60.00")
        val rates = mapOf("Pintura" to "30.00".toBigDecimal())
        for (sheets in listOf(listOf(white, painted), listOf(painted, white))) {
            val calculated = CostRollup.calculated(sheets, priced, rates).associateBy { it.itemId }
            assertEquals(setOf(white.itemId, painted.itemId), calculated.keys)
            val totals = listOf(white, painted).map { calculated.getValue(it.itemId).total?.let(Money::of) }
            assertEquals(listOf(money("49.10"), money("60.10")), totals)
            val chalet = CostRollup.of(part(painted, 33), PriceMethod.LAST, priced, rates, calculated.values.toList())
            assertEquals(money("1.82"), chalet.total)
        }
    }

    /**
     * A tinta branca sem preço deixa a placa branca, a verde e a peça sem custo, nunca zero, e cada uma diz o que falta uma vez
     * só, com o que falta nela mesma (a tinta verde e o R$/hora da pintura, que as duas pedem).
     */
    @Test fun whatIsMissingBelowGoesUpEveryLevelOnce() {
        val white = plate("10")
        val painted = greenPlate(white)
        val calculated = CostRollup.calculated(listOf(painted, white), prices - paint.materialId, emptyMap())
        assertEquals(listOf(null, null), calculated.map { it.total })
        val below = listOf(MissingCost(CostGap.PRICE, "Tinta branca"), MissingCost(CostGap.RATE, "Pintura"))
        assertEquals(below, calculated.single { it.itemId == white.itemId }.missing)
        val all = below + MissingCost(CostGap.PRICE, "Tinta verde")
        assertEquals(all, calculated.single { it.itemId == painted.itemId }.missing)
        val chalet = CostRollup.of(part(painted, 33), PriceMethod.LAST, prices, emptyMap(), calculated)
        assertNull(chalet.total)
        assertEquals(all, chalet.missing)
    }

    @Test fun thePriceMethodIsTheSimulationOne() {
        assertEquals(PriceMethod.LAST, CostRollup.method("last"))
        assertEquals(PriceMethod.AVERAGE, CostRollup.method("average"))
        for (text in listOf(null, "", "LAST", "média")) {
            assertEquals("Confira o método de preço", assertThrows<DomainError.Invalid> { CostRollup.method(text) }.message)
        }
    }
}
