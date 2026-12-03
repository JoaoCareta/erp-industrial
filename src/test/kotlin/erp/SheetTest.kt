package erp

import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

@Tag("unit")
class SheetTest {
    private val wheel = PieceLine(UUID.randomUUID(), 2, listOf("corte", "pintura"))

    @Test fun acceptsOrderedStepsAndPositiveQuantities() {
        Sheet(listOf(wheel), emptyList()).validate()
    }

    @Test fun rejectsDuplicateParts() {
        assertThrows(erp.shared.kernel.DomainError::class.java) {
            Sheet(listOf(wheel, wheel.copy(quantity = 1)), emptyList()).validate()
        }
    }

    @Test fun materialPrecisionMatchesStock() {
        fun validate(value: String) =
            Sheet(listOf(wheel), listOf(MaterialLine(UUID.randomUUID(), UUID.randomUUID(), value.toBigDecimal()))).validate()
        for (value in listOf("0.0164", "0.13333", "0.000001", "0.1234560", "999999999999.999999")) validate(value)
        for (value in listOf("0", "-1", "0.0000001", "1000000000000")) {
            assertThrows(erp.shared.kernel.DomainError::class.java) {
                validate(value)
            }
        }
    }

    @Test fun routingTimesUseTwoPlatesAndKeepOtherStages() {
        val piece = wheel.copy(piecesPerPlate = 49, minutesPerCut = 57.toBigDecimal(), stageMinutes = mapOf("pintura" to 3.toBigDecimal()))
        fun validate(line: PieceLine) = Sheet(listOf(line), emptyList()).validate()
        validate(piece)
        validate(piece.copy(piecesPerCut = 98))
        assertThrows(erp.shared.kernel.DomainError::class.java) { validate(piece.copy(piecesPerPlate = null, piecesPerCut = 49)) }
        assertThrows(erp.shared.kernel.DomainError::class.java) { validate(piece.copy(piecesPerCut = 49)) }
        assertEquals(98L, piece.cutCapacity())
        assertEquals("1.163265", piece.minutesPerKit().getValue("corte").setScale(6, java.math.RoundingMode.HALF_UP).toPlainString())
        assertEquals(3.toBigDecimal(), piece.minutesPerKit()["pintura"])
        assertEquals(piece.minutesPerKit(), piece.copy(piecesPerPlate = null, piecesPerCut = 98).minutesPerKit())
        assertEquals(0.toBigDecimal(), piece.copy(minutesPerCut = null).minutesPerKit()["corte"])
        assertEquals(piece.minutesPerKit()["corte"], piece.copy(steps = listOf("Máquina")).minutesPerKit()["Máquina"])
        assertEquals(piece.minutesPerKit()["corte"], piece.copy(steps = listOf("Laser")).minutesPerKit()["Laser"])
        for (times in listOf(mapOf("outra" to 0.toBigDecimal()), mapOf("pintura" to (-1).toBigDecimal()))) {
            assertThrows(erp.shared.kernel.DomainError::class.java) { validate(piece.copy(stageMinutes = times)) }
        }
    }

    @Test fun theFirstStepMentioningCutOrLaserTakesTheCuttingTime() {
        assertEquals("Laser CNC", wheel.copy(steps = listOf("Lixa", "Laser CNC", "Corte")).cuttingStep())
        assertEquals("Recorte", wheel.copy(steps = listOf("Lixa", "Recorte")).cuttingStep())
        assertEquals("Pintura", wheel.copy(steps = listOf("Pintura", "Lixa")).cuttingStep())
    }

    @Test fun limitsAreInclusiveAndErrorsNameThePosition() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        val other = wheel.copy(partId = UUID.randomUUID())
        Sheet(listOf(wheel.copy(quantity = 1, stageMinutes = mapOf("pintura" to 0.toBigDecimal()))), emptyList()).validate()
        assertEquals("Peça 2: confira quantidade e etapas", problem(Sheet(listOf(wheel, other.copy(quantity = 0)), emptyList())))
        assertEquals(
            "Peça 2: parâmetros de corte devem ser positivos",
            problem(Sheet(listOf(wheel, other.copy(thicknessMm = 0.toBigDecimal())), emptyList())),
        )
        val times = mapOf("corte" to 1.toBigDecimal(), "pintura" to (-1).toBigDecimal())
        assertEquals("Tempo de etapa inválido", problem(Sheet(listOf(wheel.copy(stageMinutes = times)), emptyList())))
        val cut = wheel.copy(thicknessMm = 3.toBigDecimal(), minutesPerCut = 0.toBigDecimal())
        assertEquals("Peça 1: parâmetros de corte devem ser positivos", problem(Sheet(listOf(cut), emptyList())))
        val materials = listOf("1", "0").map { MaterialLine(UUID.randomUUID(), UUID.randomUUID(), it.toBigDecimal()) }
        assertEquals(
            "Material 2: informe uma quantidade positiva com até 12 inteiros e seis casas decimais",
            problem(Sheet(listOf(wheel), materials)),
        )
        assertEquals("Inclua uma peça", problem(Sheet(emptyList(), emptyList())))
    }

    @Test fun rejectsBlankSteps() {
        assertThrows(erp.shared.kernel.DomainError::class.java) {
            Sheet(listOf(wheel.copy(steps = listOf("corte", " "))), emptyList()).validate()
        }
    }
}
