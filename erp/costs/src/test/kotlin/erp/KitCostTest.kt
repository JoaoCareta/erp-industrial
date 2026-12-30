package erp

import erp.costs.domain.CostFields
import erp.costs.domain.CostGap
import erp.costs.domain.CostRollup
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.MissingCost
import erp.costs.domain.StageRate
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/**
 * Composição, 4.4: o custo do kit sobe o último nível. Cada peça entra pelo custo calculado da ficha congelada na versão, com
 * a precisão cheia, e o item direto pelo preço em uso (ou pelo custo calculado, se for produto intermediário). Só a saída arredonda.
 */
@Tag("unit")
class KitCostTest {
    private val raw = input("MDF", "Placa MDF crua 2,5 mm", "PL", "1")
    private val paint = input("TB", "Tinta branca", "L", "0.15")
    private val carton = input("CX", "Caixa", "CX", "1")
    private val painted = ItemComposition(UUID.randomUUID(), 1, listOf(raw, paint), mapOf("Pintura" to quantity("0")))

    private fun price(line: CompositionInput, text: String) =
        line.materialId to UnitPrice(UnitCost.of(text.toBigDecimal()), checkNotNull(line.unitId))

    private fun quantity(text: String) = Quantity.of(text.toBigDecimal())

    private fun money(text: String) = Money.of(text.toBigDecimal())

    private fun input(code: String, name: String, unit: String, perUnit: String) =
        CompositionInput(UUID.randomUUID(), code, name, UUID.randomUUID(), unit, quantity(perUnit))

    /** A peça do plano: a fração de placa pintada que cabe numa peça ([perPlate] por placa) e [cut] min de corte por peça. */
    private fun part(perPlate: Int, cut: String): ItemComposition {
        val share = Quantity.of(BigDecimal.ONE.divide(perPlate.toBigDecimal(), MathContext.DECIMAL128))
        val board = CompositionInput(painted.itemId, "PBP", "Placa branca pintada", raw.unitId, "PL", share)
        return ItemComposition(UUID.randomUUID(), 1, listOf(board), mapOf("Corte Laser" to quantity(cut)))
    }

    /** A Vila Natalina 2 do plano: 1 Chalé (33 por placa), 2 Casinhas (49 por placa) e a caixa como item direto. */
    private fun kit(cut: String = "0"): ItemComposition {
        val (chalet, house) = listOf(part(33, cut), part(49, cut))
        fun line(part: ItemComposition, name: String, perKit: String) =
            CompositionInput(part.itemId, name.take(3), name, null, null, quantity(perKit))
        val lines = listOf(line(chalet, "Chalé A Branca", "1"), line(house, "Casinha Branca", "2"), carton)
        return ItemComposition(UUID.randomUUID(), 1, lines, emptyMap(), listOf(chalet, house))
    }

    private fun prices(paintPrice: String) = mapOf(
        price(raw, "39.60"),
        price(paint, paintPrice),
        price(carton, "2"),
    )

    /** O custo do kit como o ItemCostService o monta: o produto intermediário, as peças sobre ele e o kit sobre as peças. */
    private fun cost(kit: ItemComposition, paintPrice: String, rates: Map<String, BigDecimal> = emptyMap()) =
        prices(paintPrice).let { priced ->
            val intermediateProduct = listOf(CostRollup.calculated(painted, priced, rates))
            val parts = kit.parts.map { CostRollup.calculated(it, priced, rates, intermediateProduct) }
            CostRollup.of(kit, PriceMethod.LAST, priced, rates, intermediateProduct + parts)
        }

    /** A simulação da mesma versão: os materiais e os minutos do kit, com a precisão cheia, a [rate] R$/hora em cada etapa. */
    private fun simulation(kit: ItemComposition, paintPrice: String, rate: String = "0") = prices(paintPrice).let { priced ->
        val (materials, minutes) = CostSimulation.routed(kit)
        val stages = Estimate("last", minutes.keys.map { StageRate(it, rate = rate) }, "0")
        val calculated = listOf(CostRollup.calculated(painted, priced, emptyMap()))
        CostSimulation.quote(materials, minutes.keys.toList(), minutes, stages, priced, CostFields.ALL, calculated)
    }

    /** R$ 5,14 com os preços do plano e R$ 5,24 com a tinta a R$ 40,00, sem republicar nenhuma ficha; uma linha por item. */
    @Test fun theKitOfThePlanCostsFiveReaisAndFourteenCents() {
        val plan = cost(kit(), "30")
        assertEquals(money("5.14"), plan.total)
        assertEquals(listOf("5.14", "0.00"), listOf(plan.materials, plan.labor).map { it.toString() })
        assertEquals(listOf("Chalé A Branca", "Casinha Branca", "Caixa"), plan.inputs.map { it.name })
        assertEquals(listOf("1.34", "0.90", "2.00"), plan.inputs.map { it.unitCost.toString() })
        assertEquals(listOf("1.34", "1.80", "2.00"), plan.inputs.map { it.amount.toString() })
        assertEquals(listOf(null, null, "CX"), plan.inputs.map { it.unitCode })
        assertEquals(money("5.24"), cost(kit(), "40").total)
    }

    /**
     * A mão de obra conta no nível em que a etapa está: a peça é cortada na OS do kit, então os minutos dela sobem para as etapas
     * do kit e a linha da peça leva só os materiais dela (correção 1 da Fase 4A). Sem R$/hora, o kit fica indeterminado com os
     * materiais já somados; a R$ 60,00/h, 5,14 de materiais e 0,30 de mão de obra, subtotal a subtotal como a simulação.
     */
    @Test fun theLaborOfThePartsCountsInTheKitStages() {
        val unpriced = cost(kit("0.1"), "30")
        assertNull(unpriced.total)
        assertEquals("5.14", unpriced.materials.toString())
        assertEquals(listOf(MissingCost(CostGap.RATE, "Corte Laser")), unpriced.missing)
        val priced = cost(kit("0.1"), "30", mapOf("Corte Laser" to "60".toBigDecimal()))
        assertEquals(listOf("1.34", "0.90", "2.00"), priced.inputs.map { it.unitCost.toString() })
        val stages = priced.stages.map { listOf(it.name, it.minutes.toString(), it.rate.toString(), it.amount.toString()) }
        assertEquals(listOf(listOf("Corte Laser", "0.3", "60.00", "0.30")), stages)
        assertEquals(listOf("5.14", "0.30", "5.44"), listOf(priced.materials, priced.labor, priced.total).map { it.toString() })
        val quote = simulation(kit("0.1"), "30", "60")
        assertEquals(listOf(quote.materialTotal, quote.labor), listOf(priced.materials, priced.labor))
    }

    /**
     * A simulação soma os materiais e os minutos do kit com a precisão cheia: a placa pintada (1/33 + 2/49) pelo custo
     * calculado dá o mesmo R$ 5,14 que somar as peças, e a quantidade aparece com seis casas.
     */
    @Test fun theSimulationSumsTheKitMaterialsWithFullPrecision() {
        val (materials, minutes) = CostSimulation.routed(kit("0.1"))
        assertEquals(listOf("Placa branca pintada", "Caixa"), materials.map { it.name })
        val third = BigDecimal.ONE.divide(33.toBigDecimal(), MathContext.DECIMAL128)
        val board = third + 2.toBigDecimal() * BigDecimal.ONE.divide(49.toBigDecimal(), MathContext.DECIMAL128)
        assertEquals(Quantity.of(board), materials[0].perKit)
        assertEquals(mapOf("Corte Laser" to quantity("0.3")), minutes)
        val (plan, paint40) = listOf("30", "40").map { simulation(kit("0.1"), it) }
        assertEquals(listOf(money("5.14"), money("5.24")), listOf(plan.materialTotal, paint40.materialTotal))
        assertEquals(listOf("0.071119", "1"), plan.materials.map { it.quantity })
    }
}
