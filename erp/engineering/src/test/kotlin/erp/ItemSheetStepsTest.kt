package erp

import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.SubproductMaterial
import erp.engineering.domain.SubproductSheet
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.MathContext
import java.util.UUID

/**
 * Merge do #44 no #45: as etapas da ficha da peça e da de subproduto em registro. A etapa delas não leva Material (D1): o
 * material vai no insumo, com "Consumido em", ou na matéria-prima. O corte soma o calculado e os parâmetros Tempo (D4).
 */
@Tag("unit")
class ItemSheetStepsTest {
    private val board = UUID.randomUUID()
    private val plate = UUID.randomUUID()
    private fun time(minutes: String) = StepParameter(ParameterKind.TIME, "Ajuste", minutes = minutes.toBigDecimal())
    private val paint =
        StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = UUID.randomUUID(), unitId = plate, quantity = "1".toBigDecimal())
    private val color = StepParameter(ParameterKind.INFO, "Cor", text = "Branca")

    /** O Chalé: 33 por placa, 57 min por corte (2 placas): 57 ÷ 66 por peça no corte, mais 0,5 min de ajuste. */
    private val part = PartSheet(
        listOf(PartInput(board, plate, plate = true)),
        listOf(RouteStep("Corte Laser", "corte-laser", listOf(time("0.5"), color)), RouteStep("Limpeza", "pintura", listOf(time("0.4")))),
        mapOf("Corte Laser" to 9.toBigDecimal()),
        piecesPerPlate = 33,
        minutesPerCut = 57.toBigDecimal(),
    )

    @Test fun thePartStepTakesTimeAndInfoButNoMaterial() {
        part.validate()
        val withPaint = part.copy(steps = part.steps.map { it.copy(parameters = it.parameters + paint) })
        val refused = assertThrows<DomainError.Invalid> { withPaint.validate() }
        assertEquals("Peça: a etapa Corte Laser não leva material; use o insumo com Consumido em", refused.message)
    }

    /** Tempo por ciclo: "a cada" é um inteiro de 1 a 100.000, em qualquer ficha; vazio, o tempo é por peça. */
    @Test fun aTimePerCycleGoesFromOneToTheLimit() {
        fun every(units: Int) =
            part.copy(steps = listOf(RouteStep("Corte", parameters = listOf(time("120").copy(every = units)))), stageMinutes = emptyMap())
        for (units in listOf(1, 100_000)) every(units).validate()
        for (units in listOf(-1, 0, 100_001)) {
            val refused = assertThrows<DomainError.Invalid> { every(units).validate() }
            assertEquals("Peça: em a cada, use de 1 a 100000 na etapa Corte", refused.message)
        }
    }

    @Test fun theSubproductStepTakesNoMaterialEither() {
        val sheet =
            SubproductSheet(
                listOf(SubproductMaterial(board, plate, "1".toBigDecimal())),
                listOf(RouteStep("Pintura", "pintura", listOf(time("10")))),
            )
        sheet.validate()
        assertEquals(0, 10.toBigDecimal().compareTo(sheet.minutesPerUnit().getValue("Pintura")))
        val refused =
            assertThrows<DomainError.Invalid> { sheet.copy(steps = listOf(RouteStep("Pintura", "pintura", listOf(paint)))).validate() }
        assertEquals("Subproduto: a etapa Pintura não leva material; use a matéria-prima da ficha", refused.message)
    }

    /** D4: no corte, o calculado (57 ÷ 66) mais o Tempo; o minuto antigo do corte (9) fica de fora, com parâmetros de corte. */
    @Test fun theCuttingStepOfThePartAddsItsTimeToTheCalculatedCut() {
        val minutes = part.minutesPerPiece()
        val cut = 57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128) + "0.5".toBigDecimal()
        assertEquals(0, cut.compareTo(minutes.getValue("Corte Laser")))
        assertEquals(0, "0.4".toBigDecimal().compareTo(minutes.getValue("Limpeza")))
        val uncut = part.copy(piecesPerPlate = null, minutesPerCut = null).minutesPerPiece()
        assertEquals(0, "9.5".toBigDecimal().compareTo(uncut.getValue("Corte Laser")))
    }
}
