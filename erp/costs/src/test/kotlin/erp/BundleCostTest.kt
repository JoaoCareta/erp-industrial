package erp

import erp.costs.domain.CostFields
import erp.costs.domain.CostGap
import erp.costs.domain.CostRollup
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.MissingCost
import erp.costs.domain.StageRate
import erp.engineering.api.BundledComposition
import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.UnitPrice
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Kit de produtos (ADR 0028): o custo do kit soma o custo por unidade da última ficha publicada de cada produto × a quantidade
 * por unidade do kit, as matérias-primas e as etapas do kit. A mão de obra do produto fica no custo dele, não nas etapas do kit.
 */
@Tag("unit")
class BundleCostTest {
    private val steel = input("ACO", "Aço", "KG", "1")
    private val carton = input("CX", "Caixa", "CX", "1")
    private val rates = mapOf("Corte" to "60".toBigDecimal(), "Embalagem" to "60".toBigDecimal())
    private val prices = mapOf(price(steel, "2"), price(carton, "1.5"))

    /** O Shuriken: 1 kg de aço a R$ 2,00 e 10 min de corte a R$ 60,00/h, R$ 12,00 por unidade. */
    private val shuriken = ItemComposition(UUID.randomUUID(), 3, listOf(steel), mapOf("Corte" to quantity("10")))

    private fun price(line: CompositionInput, text: String) =
        line.materialId to UnitPrice(UnitCost.of(text.toBigDecimal()), checkNotNull(line.unitId))

    private fun quantity(text: String) = Quantity.of(text.toBigDecimal())

    private fun input(code: String, name: String, unit: String, perUnit: String) =
        CompositionInput(UUID.randomUUID(), code, name, UUID.randomUUID(), unit, quantity(perUnit))

    private fun product(id: UUID, name: String, perBundle: String, sheet: ItemComposition?) =
        BundledComposition(CompositionInput(id, name.take(3), name, null, null, quantity(perBundle)), sheet)

    /** O Kit Ninja: [products], a caixa e 6 min de embalagem. */
    private fun kit(vararg products: BundledComposition) =
        ItemComposition(UUID.randomUUID(), 1, listOf(carton), mapOf("Embalagem" to quantity("6")), products = products.toList())

    @Test fun aBundleCostsItsProductsByTheirSheets() {
        val cost = CostRollup.of(kit(product(shuriken.itemId, "Shuriken", "2", shuriken)), PriceMethod.LAST, prices, rates)
        assertEquals(
            listOf("24.00", "1.50", "6.00", "31.50"),
            listOf(cost.products, cost.materials, cost.labor, cost.total).map {
                it.toString()
            },
        )
        assertEquals(listOf("Shuriken", "Caixa"), cost.inputs.map { it.name })
        assertEquals(listOf("12.00", "1.50"), cost.inputs.map { it.unitCost.toString() })
        assertEquals(listOf("24.00", "1.50"), cost.inputs.map { it.amount.toString() })
        assertEquals(listOf(null, "CX"), cost.inputs.map { it.unitCode })
        assertEquals(listOf("Embalagem"), cost.stages.map { it.name })
        assertEquals(emptyList<MissingCost>(), cost.missing)
        val plain = CostRollup.of(shuriken, PriceMethod.LAST, prices, rates)
        assertEquals(
            listOf("0.00", "2.00", "10.00", "12.00"),
            listOf(plain.products, plain.materials, plain.labor, plain.total).map {
                it.toString()
            },
        )
    }

    /** Sem ficha publicada, o produto deixa o kit indeterminado e diz qual falta; o que falta na ficha dele também sobe. */
    @Test fun aBundleWithoutAProductSheetSaysWhichIsMissing() {
        val bandana = product(UUID.randomUUID(), "Bandana", "1", null)
        val cost = CostRollup.of(kit(bandana, product(shuriken.itemId, "Shuriken", "2", shuriken)), PriceMethod.LAST, prices, rates)
        assertNull(cost.total)
        assertNull(cost.products)
        assertEquals("1.50", cost.materials.toString())
        assertEquals(listOf(MissingCost(CostGap.SHEET, "Bandana")), cost.missing)
        val packing = mapOf("Embalagem" to "60".toBigDecimal())
        val unrated = CostRollup.of(kit(product(shuriken.itemId, "Shuriken", "2", shuriken)), PriceMethod.LAST, prices, packing)
        assertEquals(listOf(MissingCost(CostGap.RATE, "Corte")), unrated.missing)
        assertEquals("sheet", CostGap.SHEET.key)
    }

    /** A simulação da mesma versão: cada produto é uma linha "un" pelo custo calculado dele; a soma bate com o custo do kit. */
    @Test fun theSimulationPricesEachProductByItsCalculatedCost() {
        val bundle = kit(product(shuriken.itemId, "Shuriken", "2", shuriken))
        val (materials, minutes) = CostSimulation.routed(bundle)
        assertEquals(listOf("Shuriken" to "un", "Caixa" to "CX"), materials.map { it.name to it.unitCode })
        val calculated = CostRollup.products(bundle, prices, rates)
        val stages = Estimate("last", minutes.keys.map { StageRate(it, rate = "60") }, "0")
        val quote = CostSimulation.quote(materials, minutes.keys.toList(), minutes, stages, prices, CostFields.ALL, calculated)
        assertEquals(listOf(true, false), quote.materials.map { it.calculated })
        assertEquals(listOf("24.00", "1.50"), quote.materials.map { it.amount.toString() })
        assertEquals(listOf("25.50", "6.00"), listOf(quote.materialTotal, quote.labor).map { it.toString() })
    }
}
