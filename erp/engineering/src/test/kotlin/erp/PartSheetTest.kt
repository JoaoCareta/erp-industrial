package erp

import erp.engineering.api.PublishedInput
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

/** Composição, Fase 3: a ficha da peça diz o que ela consome (produto intermediário ou matéria-prima) e as etapas. */
@Tag("unit")
class PartSheetTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val plate = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "contagem"))
    private val gram = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("G", "Grama", dimension = "massa"))
    private val painted = material("PBP", "Placa branca pintada", plate, intermediateProduct = true)
    private val glue = material("COLA", "Cola", gram)
    private val chalet = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé A Branca"))
    private val found = listOf(category, plate, gram, painted, glue, chalet).associateBy { it.id }

    private fun material(code: String, name: String, unit: Item, intermediateProduct: Boolean = false) = Item(
        UUID.randomUUID(),
        Kind.MATERIAL,
        ItemInput(code, name, categoryId = category.id, unitId = unit.id, isIntermediateProduct = intermediateProduct),
    )

    private val board = PartInput(painted.id, plate.id, piecesPerUnit = 33, unitsPerCycle = 2)
    private val drop = PartInput(glue.id, gram.id, perPiece = "0.5".toBigDecimal())

    private fun cut(minutes: Int, every: Int) =
        StepParameter(ParameterKind.TIME, "Tempo de corte", minutes = minutes.toBigDecimal(), every = every)

    /** O Chalé do plano: a placa pintada rende 33 peças e sai de 2 em 2, 57 min a cada 66 peças, e cola na montagem. */
    private val sheet = PartSheet(
        listOf(board, drop),
        listOf(RouteStep("Corte Laser", parameters = listOf(cut(57, 66))), RouteStep("Limpeza"), RouteStep("Montagem")),
        mapOf("Limpeza" to "0.4".toBigDecimal()),
    )

    private fun problem(sheet: PartSheet) = assertThrows<DomainError.Invalid> { sheet.validate() }.message

    /** ADR 0016: o tempo digitado tem no máximo duas casas; a ficha antiga segue válida. */
    @Test fun whatIsTypedInThePartSheetTakesAtMostTwoPlaces() {
        assertSame(sheet, sheet.typed())
        val tooPrecise = "0.125".toBigDecimal()
        val time = StepParameter(ParameterKind.TIME, "Secagem", minutes = tooPrecise)
        for (bad in listOf(
            sheet.copy(stageMinutes = mapOf("Limpeza" to tooPrecise)),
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

    @Test fun theInputWithAYieldIsCountedByThePiecesItMakes() {
        sheet.validate()
        assertEquals(0, BigDecimal.ONE.compareTo(sheet.consumed(board, 33.toBigDecimal())))
        assertEquals(0, BigDecimal.ONE.divide(33.toBigDecimal(), MathContext.DECIMAL128).compareTo(sheet.consumed(board, BigDecimal.ONE)))
        assertEquals(0, "50".toBigDecimal().compareTo(sheet.consumed(drop, 100.toBigDecimal())))
        assertEquals(setOf(painted.id, plate.id, glue.id, gram.id), sheet.references())
    }

    /** Os minutos por peça do tempo por ciclo são os minutos do ciclo ÷ as peças dele. */
    @Test fun theMinutesOfACycleAreSharedByItsPieces() {
        val minutes = sheet.minutesPerPiece()
        assertEquals(listOf("Corte Laser", "Limpeza", "Montagem"), minutes.keys.toList())
        assertEquals(0, 57.toBigDecimal().divide(66.toBigDecimal(), MathContext.DECIMAL128).compareTo(minutes["Corte Laser"]))
        assertEquals("0.4".toBigDecimal(), minutes["Limpeza"])
        assertEquals(BigDecimal.ZERO, minutes["Montagem"])
    }

    /** "Consumido em": a etapa marcada; sem ela, a primeira do roteiro, também para a placa. */
    @Test fun eachInputIsConsumedAtAStepOfTheRoute() {
        for (input in listOf(board, drop)) {
            assertEquals("Limpeza", sheet.copy(steps = listOf(RouteStep("Limpeza"), RouteStep("Corte Laser"))).consumedAt(input))
        }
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

    /** Os números das fichas do cliente: minutos por peça, material de 300 peças e o ciclo que vai à OS. */
    @Test fun theYieldAndTheTimePerCycleCountTheClientSheets() {
        for ((perPlate, minutes) in listOf(3 to 11, 237 to 120, 850 to 45, 49 to 57)) {
            val input = board.copy(piecesPerUnit = perPlate)
            val part = PartSheet(listOf(input), listOf(RouteStep("Corte", parameters = listOf(cut(minutes, perPlate * 2)))))
            part.validate()
            val perPiece = minutes.toBigDecimal().divide((perPlate * 2).toBigDecimal(), MathContext.DECIMAL128)
            assertEquals(mapOf("Corte" to perPiece), part.minutesPerPiece())
            val plates = 300.toBigDecimal().divide(perPlate.toBigDecimal(), MathContext.DECIMAL128)
            assertEquals(plates, part.consumed(input, 300.toBigDecimal()))
            assertEquals(listOf(PublishedInput(painted.id, "Corte", null, perPlate, 2)), part.published())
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
    }

    private fun PartInput.copy(pieces: Int, units: Int) = copy(piecesPerUnit = pieces, unitsPerCycle = units)

    /** Dois tempos na mesma etapa somam, cada um pelo ciclo dele. */
    @Test fun twoTimesOfAStepAddUpEachByItsCycle() {
        val both =
            sheet.copy(steps = listOf(RouteStep("Corte", parameters = listOf(cut(57, 98), cut(10, 10)))), stageMinutes = emptyMap())
        both.validate()
        val cut = 57.toBigDecimal().divide(98.toBigDecimal(), MathContext.DECIMAL128)
        assertEquals(0, (cut + BigDecimal.ONE).compareTo(both.minutesPerPiece()["Corte"]))
    }

    @Test fun thePublishedCopyKeepsTheRegistrationsInForce() {
        val copy = PartSnapshot.of(chalet, sheet, found)
        assertSame(chalet, copy.part)
        assertSame(sheet, copy.sheet)
        assertEquals(listOf(MaterialNames(painted, plate, category), MaterialNames(glue, gram, category)), copy.materials)
        assertThrows<DomainError.Invalid> { PartSnapshot.of(chalet, sheet.copy(inputs = emptyList()), found) }
    }

    /** Matéria-prima ou produto intermediário, ativo e na unidade do cadastro; peça, produto ou cadastro ausente não é insumo. */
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
