package erp

import erp.engineering.domain.Composition
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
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
        assertEquals(
            "Peça 2: confira a quantidade e use de 1 a 50 etapas",
            problem(Sheet(listOf(wheel, other.copy(quantity = 0)), emptyList())),
        )
        assertEquals(
            "Peça 2: parâmetros de corte devem ser positivos",
            problem(Sheet(listOf(wheel, other.copy(thicknessMm = 0.toBigDecimal())), emptyList())),
        )
        val times = mapOf("corte" to 1.toBigDecimal(), "pintura" to (-1).toBigDecimal())
        assertEquals(
            "Tempo de etapa inválido: até 100000 minutos com seis casas",
            problem(Sheet(listOf(wheel.copy(stageMinutes = times)), emptyList())),
        )
        val cut = wheel.copy(thicknessMm = 3.toBigDecimal(), minutesPerCut = 0.toBigDecimal())
        assertEquals("Peça 1: parâmetros de corte devem ser positivos", problem(Sheet(listOf(cut), emptyList())))
        val materials = listOf("1", "0").map { MaterialLine(UUID.randomUUID(), UUID.randomUUID(), it.toBigDecimal()) }
        assertEquals(
            "Material 2: informe uma quantidade positiva com até 12 inteiros e seis casas decimais",
            problem(Sheet(listOf(wheel), materials)),
        )
        assertEquals("Inclua uma peça", problem(Sheet(emptyList(), emptyList())))
    }

    /**
     * Composição, 4.1: a linha sem roteiro é a peça pela ficha publicada dela, só com a quantidade por kit; etapas, corte e
     * minutos vêm da ficha da peça. A linha com roteiro é a do formato antigo e continua valendo, inclusive ao lado da outra.
     */
    @Test fun aPieceWithoutRouteFollowsItsPartSheet() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        val chalet = PieceLine(UUID.randomUUID(), 1)
        Sheet(listOf(chalet, wheel), emptyList()).validate()
        Sheet(listOf(chalet.copy(quantity = 100_000)), emptyList()).validate()
        assertFalse(chalet.routed())
        assertTrue(wheel.routed())
        for (line in listOf(
            chalet.copy(thicknessMm = 3.toBigDecimal()),
            chalet.copy(piecesPerPlate = 33),
            chalet.copy(piecesPerCut = 66),
            chalet.copy(minutesPerCut = 1.toBigDecimal()),
            chalet.copy(stageMinutes = mapOf("Corte" to 1.toBigDecimal())),
        )) {
            assertEquals("Peça 1: o roteiro e o corte vêm da ficha da peça", problem(Sheet(listOf(line), emptyList())), line.toString())
        }
        val none = Sheet(listOf(wheel, chalet.copy(quantity = 0)), emptyList())
        assertEquals("Peça 2: confira a quantidade e use de 1 a 50 etapas", problem(none))
    }

    @Test fun rejectsBlankSteps() {
        assertThrows(erp.shared.kernel.DomainError::class.java) {
            Sheet(listOf(wheel.copy(steps = listOf("corte", " "))), emptyList()).validate()
        }
    }

    /** Auditoria N2, N4 e N9: tetos de tempo, de roteiro e de linhas; sem repetição e sem consumir a própria saída. */
    @Test fun sheetsHaveCeilingsAndNoRepeatedOrSelfConsumedLines() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        fun one(line: PieceLine, materials: List<MaterialLine> = emptyList(), output: StockOutput? = null) =
            Sheet(listOf(line), materials, output)
        one(wheel.copy(steps = (1..50).map { "e$it" }, stageMinutes = mapOf("e1" to "100000".toBigDecimal()))).validate()
        one(
            wheel.copy(steps = listOf("x".repeat(80)), thicknessMm = "1000".toBigDecimal(), minutesPerCut = "0.000001".toBigDecimal()),
        ).validate()
        assertEquals("Peça 1: confira a quantidade e use de 1 a 50 etapas", problem(one(wheel.copy(steps = (1..51).map { "e$it" }))))
        assertEquals("Peça 1: use nomes de etapa com até 80 caracteres", problem(one(wheel.copy(steps = listOf("x".repeat(81))))))
        assertEquals("Peça 1: use nomes de etapa com até 80 caracteres", problem(one(wheel.copy(steps = listOf("cor\u200Bte")))))
        assertEquals("Peça 1: etapa repetida no roteiro", problem(one(wheel.copy(steps = listOf("corte", "corte")))))
        for (time in listOf("100000.000001", "1E+18", "0.0000001")) {
            val message = problem(one(wheel.copy(stageMinutes = mapOf("corte" to time.toBigDecimal()))))
            assertEquals("Tempo de etapa inválido: até 100000 minutos com seis casas", message, time)
        }
        for (line in listOf(
            wheel.copy(thicknessMm = "1000.1".toBigDecimal()),
            wheel.copy(minutesPerCut = "100001".toBigDecimal()),
            wheel.copy(piecesPerPlate = 100_001),
        )) {
            assertEquals("Peça 1: confira espessura, minutos por corte e peças por placa", problem(one(line)))
        }
        assertEquals("Peça 1: confira a quantidade e use de 1 a 50 etapas", problem(one(wheel.copy(quantity = 100_001))))
        one(wheel.copy(piecesPerPlate = 100_000)).validate()
        assertEquals("Peça 1: use nomes de etapa com até 80 caracteres", problem(one(wheel.copy(steps = listOf("corte", "")))))
        val material = MaterialLine(UUID.randomUUID(), UUID.randomUUID(), "1".toBigDecimal())
        assertEquals("Material repetido", problem(one(wheel, listOf(material, material.copy(quantity = "2".toBigDecimal())))))
        assertEquals(
            "A ficha não pode consumir o material que ela mesma produz",
            problem(one(wheel, listOf(material), StockOutput(material.materialId, material.unitId))),
        )
        val many = (1..200).map { MaterialLine(UUID.randomUUID(), UUID.randomUUID(), "1".toBigDecimal()) }
        assertEquals("Use no máximo 200 linhas na ficha", problem(one(wheel, many)))
        one(wheel, many.drop(1)).validate()
    }

    @Test fun publishingRefusesACycleBetweenSheets() {
        val (a, b, c, d) = List(4) { UUID.randomUUID() }
        fun sheet(input: UUID, output: UUID) =
            Sheet(listOf(wheel), listOf(MaterialLine(input, UUID.randomUUID(), "1".toBigDecimal())), StockOutput(output, UUID.randomUUID()))
        val uses = mapOf(b to setOf(c), c to setOf(d))
        Composition.requireAcyclic(sheet(a, b), uses)
        Composition.requireAcyclic(Sheet(listOf(wheel), emptyList()), uses)
        val error = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) { Composition.requireAcyclic(sheet(d, b), uses) }
        assertEquals("A ficha forma um ciclo com outra ficha publicada", error.message)
        Composition.requireAcyclic(sheet(d, a), mapOf(a to setOf(b), b to setOf(a)))
    }

    /**
     * Composição, lacuna da Fase 2: a saída da ficha vira subproduto, e a matéria-prima da ficha publicada de um subproduto
     * não pode sê-lo. A ficha de kit, sem saída, nem pergunta.
     */
    @Test fun theOutputIsNotARawMaterialOfAPublishedSubproduct() {
        val (raw, cut) = List(2) { UUID.randomUUID() }
        val asked = mutableListOf<UUID>()
        val used = { id: UUID -> (id == raw).also { asked += id } }
        fun producing(output: UUID) = Sheet(listOf(wheel), emptyList(), StockOutput(output, UUID.randomUUID()))
        Composition.requireOutputNotRaw(Sheet(listOf(wheel), emptyList()), used)
        assertEquals(emptyList<UUID>(), asked)
        Composition.requireOutputNotRaw(producing(cut), used)
        val refused = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) {
            Composition.requireOutputNotRaw(producing(raw), used)
        }
        val message = "O material de saída entra na ficha publicada de um subproduto e não pode ser produzido por esta ficha"
        assertEquals(message, refused.message)
        assertEquals(listOf(cut, raw), asked)
    }
}
