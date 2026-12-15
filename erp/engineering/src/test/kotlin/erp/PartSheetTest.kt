package erp

import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.PartDraft
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.SheetLimits
import erp.engineering.domain.asPart
import erp.engineering.domain.typed
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/** Composição, Fase 3: a ficha da peça diz o que ela consome (subproduto ou matéria-prima), as etapas e o corte. */
@Tag("unit")
class PartSheetTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val plate = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "contagem"))
    private val gram = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("G", "Grama", dimension = "massa"))
    private val painted = material("PBP", "Placa branca pintada", plate, subproduct = true)
    private val glue = material("COLA", "Cola", gram)
    private val chalet = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé A Branca"))
    private val found = listOf(category, plate, gram, painted, glue, chalet).associateBy { it.id }

    private fun material(code: String, name: String, unit: Item, subproduct: Boolean = false) =
        Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput(code, name, categoryId = category.id, unitId = unit.id, isSubproduct = subproduct))

    private val board = PartInput(painted.id, plate.id, plate = true)
    private val drop = PartInput(glue.id, gram.id, perPiece = "0.5".toBigDecimal())

    /** O Chalé do plano: a placa pintada, 33 peças por placa, cortada a 57 min por corte, e cola na montagem. */
    private val sheet = PartSheet(
        listOf(board, drop),
        listOf(RouteStep("Corte Laser"), RouteStep("Limpeza"), RouteStep("Montagem")),
        mapOf("Limpeza" to "0.4".toBigDecimal()),
        thicknessMm = "2.5".toBigDecimal(),
        piecesPerPlate = 33,
        minutesPerCut = 57.toBigDecimal(),
    )

    private fun problem(sheet: PartSheet) = assertThrows<DomainError.Invalid> { sheet.validate() }.message

    /** ADR 0016: o tempo e o corte digitados têm no máximo duas casas; a ficha antiga segue válida. */
    @Test fun whatIsTypedInThePartSheetTakesAtMostTwoPlaces() {
        assertSame(sheet, sheet.typed())
        val tooPrecise = "0.125".toBigDecimal()
        val time = StepParameter(ParameterKind.TIME, "Secagem", minutes = tooPrecise)
        for (bad in listOf(
            sheet.copy(stageMinutes = mapOf("Limpeza" to tooPrecise)),
            sheet.copy(thicknessMm = tooPrecise),
            sheet.copy(minutesPerCut = tooPrecise),
            sheet.copy(steps = sheet.steps.dropLast(1) + RouteStep("Montagem", parameters = listOf(time))),
        )) {
            bad.validate()
            assertEquals("Informe no máximo 2 casas decimais", assertThrows<DomainError.Invalid> { bad.typed() }.message)
        }
    }

    /** ADR 0018: a quantidade por peça aceita quatro casas (0,0037 GL de tinta por peça); a quinta tem a recusa própria. */
    @Test fun theQuantityPerPieceTakesFourPlaces() {
        val painted = sheet.copy(inputs = listOf(board, drop.copy(perPiece = "0.0037".toBigDecimal())))
        assertSame(painted, painted.typed())
        val tooPrecise = sheet.copy(inputs = listOf(board, drop.copy(perPiece = "0.00375".toBigDecimal())))
        tooPrecise.validate()
        assertEquals("Informe no máximo 4 casas decimais", assertThrows<DomainError.Invalid> { tooPrecise.typed() }.message)
    }

    @Test fun thePlateIsCountedByThePiecesPerPlate() {
        sheet.validate()
        assertEquals(0, BigDecimal.ONE.compareTo(sheet.consumed(board, 33.toBigDecimal())))
        assertEquals(0, BigDecimal.ONE.divide(33.toBigDecimal(), MathContext.DECIMAL128).compareTo(sheet.consumed(board, BigDecimal.ONE)))
        assertEquals(0, "50".toBigDecimal().compareTo(sheet.consumed(drop, 100.toBigDecimal())))
        assertEquals(setOf(painted.id, plate.id, glue.id, gram.id), sheet.references())
    }

    /** Os minutos de corte por peça são os minutos por corte ÷ (2 × peças por placa), como na ficha do produto. */
    @Test fun theCutMinutesComeFromTwoPlatesPerCut() {
        val minutes = sheet.minutesPerPiece()
        assertEquals(listOf("Corte Laser", "Limpeza", "Montagem"), minutes.keys.toList())
        assertEquals(0, 57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128).compareTo(minutes["Corte Laser"]))
        assertEquals("0.4".toBigDecimal(), minutes["Limpeza"])
        assertEquals(BigDecimal.ZERO, minutes["Montagem"])
        assertEquals(BigDecimal.ZERO, sheet.copy(minutesPerCut = null).minutesPerPiece()["Corte Laser"])
        assertEquals(BigDecimal.ZERO, sheet.copy(piecesPerPlate = null, inputs = listOf(drop)).minutesPerPiece()["Corte Laser"])
    }

    /** "Consumido em": a etapa marcada; sem ela, a de corte para a placa e a primeira etapa para os outros insumos. */
    @Test fun eachInputIsConsumedAtAStepOfTheRoute() {
        assertEquals("Corte Laser", sheet.copy(steps = listOf(RouteStep("Limpeza"), RouteStep("Corte Laser"))).consumedAt(board))
        assertEquals("Limpeza", sheet.copy(steps = listOf(RouteStep("Limpeza"), RouteStep("Corte Laser"))).consumedAt(drop))
        assertEquals("Montagem", sheet.consumedAt(drop.copy(step = "Montagem")))
        sheet.copy(inputs = listOf(board, drop.copy(step = "Montagem"))).validate()
        assertEquals(
            "Insumo 2: em Consumido em, escolha uma etapa do roteiro",
            problem(sheet.copy(inputs = listOf(board, drop.copy(step = "Pintura")))),
        )
    }

    @Test fun aPartNeedsAStepAndAnInput() {
        assertEquals("Inclua um insumo", problem(sheet.copy(inputs = emptyList())))
        val steps = "Inclua de 1 a ${SheetLimits.STEPS} etapas"
        assertEquals(steps, problem(sheet.copy(steps = emptyList(), stageMinutes = emptyMap())))
        val many = (1..SheetLimits.STEPS).map { RouteStep("Etapa $it") }
        sheet.copy(steps = many, stageMinutes = emptyMap()).validate()
        assertEquals(steps, problem(sheet.copy(steps = many + RouteStep("Etapa extra"), stageMinutes = emptyMap())))
        assertEquals("Peça: etapa repetida no roteiro", problem(sheet.copy(steps = listOf(RouteStep("Limpeza"), RouteStep("Limpeza")))))
        val time = "Tempo de etapa inválido: até 100000 minutos com duas casas"
        assertEquals(time, problem(sheet.copy(stageMinutes = mapOf("Pintura" to BigDecimal.ONE))))
    }

    @Test fun anInputIsNotRepeatedAndItsQuantityFitsTheStock() {
        assertEquals("Insumo repetido", problem(sheet.copy(inputs = listOf(board, drop, drop.copy(perPiece = BigDecimal.TEN)))))
        for (value in listOf("0.000001", "999999999999.999999")) {
            sheet.copy(inputs = listOf(board, drop.copy(perPiece = value.toBigDecimal()))).validate()
        }
        val quantity = "Insumo 2: informe uma quantidade por peça positiva com até 12 inteiros e quatro casas decimais"
        for (value in listOf("0", "-1", "0.0000001", "1000000000000")) {
            assertEquals(quantity, problem(sheet.copy(inputs = listOf(board, drop.copy(perPiece = value.toBigDecimal())))))
        }
        val lines = (1..SheetLimits.LINES).map { PartInput(UUID.randomUUID(), gram.id, BigDecimal.ONE) }
        sheet.copy(inputs = lines).validate()
        val more = lines + PartInput(UUID.randomUUID(), gram.id, BigDecimal.ONE)
        assertEquals("Use no máximo ${SheetLimits.LINES} insumos na ficha", problem(sheet.copy(inputs = more)))
    }

    /**
     * O insumo que rende N peças e o tempo por ciclo, com os campos do cliente, dão os mesmos minutos, o mesmo material e a
     * mesma baixa na OS que o bloco fixo do laser: as peças por placa e os minutos por corte das fichas dele.
     */
    @Test fun theYieldAndTheTimePerCycleCountTheSameAsTheLaserBlock() {
        for ((perPlate, minutes) in listOf(3 to 11, 237 to 120, 850 to 45, 49 to 57)) {
            val time = StepParameter(ParameterKind.TIME, "Tempo de corte", minutes = minutes.toBigDecimal(), every = perPlate * 2)
            val block =
                PartSheet(listOf(board), listOf(RouteStep("Corte")), piecesPerPlate = perPlate, minutesPerCut = minutes.toBigDecimal())
            val input = board.copy(plate = false, piecesPerUnit = perPlate, unitsPerCycle = 2)
            val free = PartSheet(listOf(input), listOf(RouteStep("Corte", parameters = listOf(time))))
            free.validate()
            assertEquals(block.minutesPerPiece(), free.minutesPerPiece())
            assertEquals(block.consumed(board, 300.toBigDecimal()), free.consumed(input, 300.toBigDecimal()))
            assertEquals(block.published(), free.published())
        }
    }

    /** O insumo diz quanto leva por peça ou quantas peças rende, nunca os dois; "sai de" vazio vale 1. */
    @Test fun anInputHasAQuantityOrAYield() {
        fun with(input: PartInput) = sheet.copy(inputs = listOf(input, board))
        val yields = drop.copy(perPiece = null, piecesPerUnit = 270)
        val either = "Insumo 1: informe a quantidade por peça ou o rendimento"
        for (bad in listOf(drop.copy(piecesPerUnit = 270), drop.copy(perPiece = null), drop.copy(unitsPerCycle = 2))) {
            assertEquals(either, problem(with(bad)))
        }
        assertEquals(either, problem(with(drop.copy(perPiece = null, unitsPerCycle = 2))))
        for (pieces in listOf(0, 100_001)) {
            assertEquals("Insumo 1: o rendimento vai de 1 a 100000 peças", problem(with(yields.copy(piecesPerUnit = pieces))))
        }
        for (units in listOf(0, 100_001)) {
            assertEquals("Insumo 1: em sai de, use de 1 a 100000", problem(with(yields.copy(unitsPerCycle = units))))
        }
        for (good in listOf(yields, yields.copy(piecesPerUnit = 1, unitsPerCycle = 1), yields.copy(100_000, 100_000))) with(good).validate()
        assertEquals(listOf(270, 1), with(yields).published().first().let { listOf(it.piecesPerPlate, it.platesPerCut) })
        val second = board.copy(plate = false, piecesPerUnit = 33, unitsPerCycle = 2)
        sheet.copy(inputs = listOf(yields, second), piecesPerPlate = null).validate()
    }

    private fun PartInput.copy(pieces: Int, units: Int) = copy(piecesPerUnit = pieces, unitsPerCycle = units)

    /** Na transição, o bloco do laser e o tempo por ciclo na mesma etapa somam, como o bloco e o tempo comum já somam. */
    @Test fun theLaserBlockAndTheTimePerCycleAddUp() {
        val time = StepParameter(ParameterKind.TIME, "Tempo", minutes = BigDecimal.TEN, every = 10)
        val both = sheet.copy(steps = listOf(RouteStep("Corte", parameters = listOf(time))), piecesPerPlate = 49, stageMinutes = emptyMap())
        both.validate()
        val cut = 57.toBigDecimal().divide(98.toBigDecimal(), MathContext.DECIMAL128)
        assertEquals(0, (cut + BigDecimal.ONE).compareTo(both.minutesPerPiece()["Corte"]))
    }

    /** A placa do corte não leva quantidade por peça, e é uma só: a fração sai das peças por placa. */
    @Test fun thePlateOfTheCutNeedsThePiecesPerPlate() {
        val counted = "Insumo 1: a placa do corte é contada pelas peças por placa; informe-as e deixe a quantidade por peça vazia"
        assertEquals(counted, problem(sheet.copy(piecesPerPlate = null)))
        for (bad in listOf(board.copy(perPiece = BigDecimal.ONE), board.copy(piecesPerUnit = 33), board.copy(unitsPerCycle = 2))) {
            assertEquals(counted, problem(sheet.copy(inputs = listOf(bad, drop))))
        }
        val twoPlates = sheet.copy(inputs = listOf(board, drop.copy(plate = true, perPiece = null)))
        assertEquals("Marque uma placa só para o corte", problem(twoPlates))
        sheet.copy(inputs = listOf(drop), piecesPerPlate = null).validate()
    }

    @Test fun theCutParametersFollowTheProductSheetRules() {
        assertEquals("Peça: parâmetros de corte devem ser positivos", problem(sheet.copy(thicknessMm = BigDecimal.ZERO)))
        assertEquals("Peça: parâmetros de corte devem ser positivos", problem(sheet.copy(piecesPerPlate = 0)))
        assertEquals("Peça: parâmetros de corte devem ser positivos", problem(sheet.copy(minutesPerCut = "-1".toBigDecimal())))
        val limits = "Peça: confira espessura, minutos por corte e peças por placa"
        assertEquals(limits, problem(sheet.copy(thicknessMm = "1000.000001".toBigDecimal())))
        assertEquals(limits, problem(sheet.copy(minutesPerCut = "100000.5".toBigDecimal())))
        assertEquals(limits, problem(sheet.copy(piecesPerPlate = SheetLimits.PIECES_PER_PLATE + 1)))
        val most = SheetLimits.PIECES_PER_PLATE
        sheet.copy(thicknessMm = "1000".toBigDecimal(), minutesPerCut = "100000".toBigDecimal(), piecesPerPlate = most).validate()
    }

    @Test fun thePublishedCopyKeepsTheRegistrationsInForce() {
        val copy = PartSnapshot.of(chalet, sheet, found)
        assertSame(chalet, copy.part)
        assertSame(sheet, copy.sheet)
        assertEquals(listOf(MaterialNames(painted, plate, category), MaterialNames(glue, gram, category)), copy.materials)
        assertThrows<DomainError.Invalid> { PartSnapshot.of(chalet, sheet.copy(inputs = emptyList()), found) }
    }

    /** Matéria-prima ou subproduto, ativo e na unidade do cadastro; peça, produto ou cadastro ausente não é insumo. */
    @Test fun anInputIsAnActiveMaterialInItsUnit() {
        val wrong = sheet.copy(inputs = listOf(board, drop.copy(unitId = plate.id)))
        assertEquals("Insumo 2: confira a unidade", assertThrows<DomainError.Invalid> { PartSnapshot.of(chalet, wrong, found) }.message)
        for (other in listOf(chalet.id, UUID.randomUUID())) {
            val missing = sheet.copy(inputs = listOf(board, drop.copy(materialId = other)))
            val error = assertThrows<DomainError.NotFound> { PartSnapshot.of(chalet, missing, found) }
            assertEquals("Cadastro ausente: material", error.message)
        }
        fun inactive(item: Item) = found + (item.id to item.copy(value = item.value.copy(active = false)))
        assertEquals("Cadastro inativo: COLA", assertThrows<DomainError.Invalid> { PartSnapshot.of(chalet, sheet, inactive(glue)) }.message)
        assertEquals("Cadastro inativo: G", assertThrows<DomainError.Invalid> { PartSnapshot.of(chalet, sheet, inactive(gram)) }.message)
        val stopped = chalet.copy(value = chalet.value.copy(active = false))
        assertEquals("Cadastro inativo: CHA", assertThrows<DomainError.Invalid> { PartSnapshot.of(stopped, sheet, found) }.message)
    }

    /** Só o cadastro de peça tem ficha de peça; para os demais cadastros, e sem cadastro, ela não existe. */
    @Test fun onlyAPartHasAPartSheet() {
        assertSame(chalet, chalet.asPart())
        for (other in listOf(glue, painted, plate, null)) {
            assertEquals("Cadastro ausente: peça", assertThrows<DomainError.NotFound> { other.asPart() }.message)
        }
    }

    /** O rascunho da ficha da peça segue a revisão do rascunho da ficha do produto. */
    @Test fun thePartDraftKeepsTheRevisionRules() {
        val draft = PartDraft(UUID.randomUUID(), 3, sheet)
        val next = sheet.copy(stageMinutes = emptyMap())
        assertEquals(PartDraft(draft.id, 4, next), draft.edit(3, published = false, next))
        val changed = "O rascunho foi alterado ou já publicado"
        assertEquals(changed, assertThrows<DomainError.Conflict> { draft.edit(2, published = false, next) }.message)
        assertEquals(changed, assertThrows<DomainError.Conflict> { draft.edit(3, published = true, next) }.message)
        draft.requireRevision(3)
        assertEquals("O rascunho foi alterado", assertThrows<DomainError.Conflict> { draft.requireRevision(4) }.message)
    }
}
