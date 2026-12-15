package erp

import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Conversion
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/**
 * Merge do #44 no #45: a conversão da linha com roteiro próprio leva as etapas em registro. Cada etapa mantém o setor e os
 * parâmetros, com o tempo por peça; o material da etapa vira insumo da peça "Consumido em" a etapa (D1). O roteiro do produto
 * fica no produto.
 */
@Tag("unit")
class ConversionStepsTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("TIN", "Tintas"))
    private val liter = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("L", "Litro", dimension = "volume"))
    private val paint = Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput("TA", "Tinta azul", categoryId = category.id, unitId = liter.id))
    private val chalet = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé"))
    private val village = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("VN2", "Vila Natalina 2"))
    private val found = listOf(category, liter, paint, chalet, village).associateBy { it.id }

    private fun time(minutes: String) = StepParameter(ParameterKind.TIME, "Secagem", minutes = minutes.toBigDecimal())
    private val color = StepParameter(ParameterKind.INFO, "Cor", text = "Azul")
    private val uses =
        StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = paint.id, unitId = liter.id, quantity = "1.5".toBigDecimal())

    /** 3 Chalés por kit; a Pintura leva 3 min e 1,5 L de tinta por kit: 0,5 L por peça, nas quatro casas do material (ADR 0018). */
    private val line = PieceLine(
        chalet.id,
        3,
        listOf(RouteStep("Montagem", "montagem"), RouteStep("Pintura", "pintura", listOf(time("3"), uses, color))),
    )
    private val packing = RouteStep("Embalagem", "montagem", listOf(time("1")))

    @Test fun theRoutedLineKeepsSectorAndParametersAndItsMaterialBecomesAnInputConsumedAtTheStep() {
        val sheet = Conversion.partSheet(line)
        val painting = RouteStep("Pintura", "pintura", listOf(time("1.00"), color))
        assertEquals(listOf(RouteStep("Montagem", "montagem"), painting), sheet.steps)
        assertEquals(listOf(PartInput(paint.id, liter.id, "0.5000".toBigDecimal(), "Pintura")), sheet.inputs)
        sheet.validate()
    }

    /**
     * O tempo por ciclo da linha é por kit: 9 min a cada 5 kits de 2 peças são 9 min a cada 10 peças, sem arredondar os
     * minutos. Se as peças do ciclo passam do teto do campo, quem divide são os minutos, como no tempo sem "a cada".
     */
    @Test fun theTimePerCycleOfTheLineCountsThePiecesInsteadOfTheKits() {
        fun converted(kits: Int) = Conversion.partSheet(
            PieceLine(chalet.id, 2, listOf(RouteStep("Pintura", parameters = listOf(time("9").copy(every = kits))))),
        ).steps.single().parameters.single()
        assertEquals(time("9").copy(every = 10), converted(5))
        assertEquals(time("9").copy(every = 100_000), converted(50_000))
        assertEquals(time("4.50").copy(every = 50_001), converted(50_001))
    }

    /** O material da etapa sem item ou sem unidade não vira insumo da peça: só o completo vai para ela. */
    @Test fun aStepMaterialWithoutItemOrUnitDoesNotBecomeAnInput() {
        val noItem = StepParameter(ParameterKind.MATERIAL, "Verniz", unitId = liter.id, quantity = "1".toBigDecimal())
        val noUnit = StepParameter(ParameterKind.MATERIAL, "Cola", materialId = UUID.randomUUID(), quantity = "1".toBigDecimal())
        val partial = PieceLine(chalet.id, 3, listOf(RouteStep("Pintura", "pintura", listOf(uses, noItem, noUnit))))
        val inputs = Conversion.partSheet(partial).inputs
        assertEquals(listOf(PartInput(paint.id, liter.id, "0.5000".toBigDecimal(), "Pintura")), inputs)
    }

    @Test fun theConvertedSheetKeepsTheProductRouteAndTheStepMaterialMustGoIntoThePart() {
        val old = Sheet(listOf(line), emptyList(), productSteps = listOf(packing))
        val snapshot = PublicationSnapshot.of(village, old) { id, kind -> CatalogRules.pick(found, id, kind) }
        val converted = Conversion.converted(snapshot, mapOf(chalet.id to Conversion.partSheet(line)), emptySet())
        assertEquals(Sheet(listOf(PieceLine(chalet.id, 3)), emptyList(), productSteps = listOf(packing)), converted)
        val bare = PartSheet(emptyList(), listOf(RouteStep("Pintura", "pintura")))
        val refused = assertThrows<DomainError.Invalid> { Conversion.converted(snapshot, mapOf(chalet.id to bare), emptySet()) }
        assertEquals("Distribua Tinta azul nos insumos de alguma peça ou mantenha como item direto", refused.message)
    }
}
