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
 * a precisão cheia, e o item direto pelo preço em uso (ou pelo custo calculado, se for subproduto). Só a saída arredonda.
 */
@Tag("unit")
class KitCostTest {
    private val raw = input("MDF", "Placa MDF crua 2,5 mm", "PL", "1")
    private val paint = input("TB", "Tinta branca", "L", "0.15")
    private val carton = input("CX", "Caixa", "CX", "1")
    private val painted = ItemComposition(UUID.randomUUID(), 1, listOf(raw, paint), mapOf("Pintura" to quantity("0")))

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
        raw.materialId to UnitCost.of("39.60".toBigDecimal()),
        paint.materialId to UnitCost.of(paintPrice.toBigDecimal()),
        carton.materialId to UnitCost.of("2".toBigDecimal()),
    )

    /** O custo do kit como o ItemCostService o monta: o subproduto, as peças sobre ele e o kit sobre as peças. */
    private fun cost(kit: ItemComposition, paintPrice: String, rates: Map<String, BigDecimal> = emptyMap()) =
        prices(paintPrice).let { priced ->
            val subproduct = listOf(CostRollup.calculated(painted, priced, rates))
            val parts = kit.parts.map { CostRollup.calculated(it, priced, rates, subproduct) }
            CostRollup.of(kit, PriceMethod.LAST, priced, rates, subproduct + parts)
        }

    /** R$ 5,14 com os preços do plano e R$ 5,24 com a tinta a R$ 40,00, sem republicar nenhuma ficha; uma linha por item. */
    @Test fun theKitOfThePlanCostsFiveReaisAndFourteenCents() {
        val plan = cost(kit(), "30")
        assertEquals(money("5.14"), plan.total)
        assertEquals(listOf("Chalé A Branca", "Casinha Branca", "Caixa"), plan.inputs.map { it.name })
        assertEquals(listOf("1.34", "0.90", "2.00"), plan.inputs.map { it.unitCost.toString() })
        assertEquals(listOf("1.34", "1.80", "2.00"), plan.inputs.map { it.amount.toString() })
        assertEquals(listOf(null, null, "CX"), plan.inputs.map { it.unitCode })
        assertEquals(money("5.24"), cost(kit(), "40").total)
    }

    /** O corte da peça sem R$/hora deixa o kit indeterminado, com o que falta na peça; com R$ 60,00/h, 0,3 min somam R$ 0,30. */
    @Test fun theLaborOfThePartsGoesUpWithThem() {
        val unpriced = cost(kit("0.1"), "30")
        assertNull(unpriced.total)
        assertEquals(listOf(MissingCost(CostGap.RATE, "Corte Laser")), unpriced.missing)
        assertEquals(money("5.44"), cost(kit("0.1"), "30", mapOf("Corte Laser" to "60".toBigDecimal())).total)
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
        val stages = Estimate("last", listOf(StageRate("Corte Laser", rate = "0")), "0")
        fun quote(paintPrice: String) = prices(paintPrice).let { priced ->
            val calculated = listOf(CostRollup.calculated(painted, priced, emptyMap()))
            val purchased = priced.mapValues { it.value.amount }
            CostSimulation.quote(materials, minutes.keys.toList(), minutes, stages, purchased, CostFields.ALL, calculated)
        }
        assertEquals(listOf(money("5.14"), money("5.24")), listOf(quote("30").materialTotal, quote("40").materialTotal))
        assertEquals(listOf("0.071119", "1"), quote("30").materials.map { it.quantity })
    }
}
