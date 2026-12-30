package erp

import erp.engineering.api.PublishedCut
import erp.engineering.api.PublishedInput
import erp.engineering.api.PublishedOutput
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.PublishedRequirement
import erp.engineering.domain.IntermediateProductDraft
import erp.engineering.domain.IntermediateProductMaterial
import erp.engineering.domain.IntermediateProductSheet
import erp.engineering.domain.IntermediateProductSnapshot
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialNames
import erp.engineering.domain.SheetLimits
import erp.engineering.domain.asIntermediateProduct
import erp.engineering.domain.typed
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.StepTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

/** Composição, Fase 2 e ADR 0027: a ficha do produto intermediário é feita de matérias-primas e de outros produtos intermediários e tem ao menos uma etapa. */
@Tag("unit")
class IntermediateProductSheetTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val plate = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "contagem"))
    private val liter = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("L", "Litro", dimension = "volume"))
    private val raw = material("MDF", "Placa MDF crua 2,5 mm", plate)
    private val paint = material("TB", "Tinta branca", liter)
    private val painted = material("PBP", "Placa branca pintada", plate, intermediateProduct = true)
    private val part = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé A Branca"))
    private val found = listOf(category, plate, liter, raw, paint, painted, part).associateBy { it.id }

    private fun material(code: String, name: String, unit: Item, intermediateProduct: Boolean = false) = Item(
        UUID.randomUUID(),
        Kind.MATERIAL,
        ItemInput(code, name, categoryId = category.id, unitId = unit.id, isIntermediateProduct = intermediateProduct),
    )

    private fun line(item: Item, perUnit: String) =
        IntermediateProductMaterial(item.id, checkNotNull(item.value.unitId), perUnit.toBigDecimal())

    /** O exemplo do plano: 1 PL de placa crua e 0,15 L de tinta, pintados. */
    private val sheet =
        IntermediateProductSheet(
            listOf(line(raw, "1"), line(paint, "0.15")),
            listOf(RouteStep("Pintura")),
            mapOf("Pintura" to "10".toBigDecimal()),
        )

    private fun problem(sheet: IntermediateProductSheet) = assertThrows<DomainError.Invalid> { sheet.validate() }.message

    private fun snapshot(sheet: IntermediateProductSheet, items: Map<UUID, Item> = found) =
        IntermediateProductSnapshot.of(painted, sheet, items)

    /** ADR 0021: na OS do produto intermediário há uma peça só, com os minutos por unidade de cada etapa. */
    @Test fun eachStageHasTheMinutesOfOneUnit() {
        val steps = sheet.copy(steps = listOf(RouteStep("Pintura"), RouteStep("Secagem")))
        val minutes = mapOf(StepTarget.Piece(0, 0) to "10".toBigDecimal(), StepTarget.Piece(0, 1) to BigDecimal.ZERO)
        assertEquals(minutes, snapshot(steps).stepMinutes())
    }

    /** ADR 0016: o tempo digitado tem no máximo duas casas; a ficha antiga segue válida. */
    @Test fun whatIsTypedInTheIntermediateProductSheetTakesAtMostTwoPlaces() {
        assertSame(sheet, sheet.typed())
        val tooPrecise = "0.125".toBigDecimal()
        val time = StepParameter(ParameterKind.TIME, "Secagem", minutes = tooPrecise)
        for (bad in listOf(
            sheet.copy(stageMinutes = mapOf("Pintura" to tooPrecise)),
            sheet.copy(steps = listOf(RouteStep("Pintura", parameters = listOf(time)))),
        )) {
            bad.validate()
            assertEquals("Informe no máximo 2 casas decimais", assertThrows<DomainError.Invalid> { bad.typed() }.message)
        }
    }

    /** ADR 0018: 1 GL de tinta rende 270 placas, então a quantidade por unidade aceita 0,0037; a quinta casa é recusada. */
    @Test fun theQuantityPerUnitTakesFourPlaces() {
        val painted = sheet.copy(materials = listOf(line(raw, "1"), line(paint, "0.0037")))
        assertSame(painted, painted.typed())
        val tooPrecise = sheet.copy(materials = listOf(line(raw, "1"), line(paint, "0.00375")))
        tooPrecise.validate()
        assertEquals("Informe no máximo 4 casas decimais", assertThrows<DomainError.Invalid> { tooPrecise.typed() }.message)
    }

    /**
     * O pedido do cliente: "1 GL rende 270 placas", no lugar da fração 0,0037. A matéria-prima diz quanto vai por unidade ou
     * quantas unidades rende, nunca os dois.
     */
    @Test fun aRawMaterialHasAQuantityOrAYield() {
        fun with(line: IntermediateProductMaterial) = sheet.copy(materials = listOf(line(raw, "1"), line))
        val yields = line(paint, "1").copy(perUnit = null, unitsYielded = 270)
        val either = "Insumo 2: informe a quantidade por unidade ou o rendimento"
        for (bad in listOf(yields.copy(perUnit = BigDecimal.ONE), yields.copy(unitsYielded = null))) {
            assertEquals(either, problem(with(bad)))
        }
        for (units in listOf(0, 100_001)) {
            assertEquals("Insumo 2: o rendimento vai de 1 a 100000 unidades", problem(with(yields.copy(unitsYielded = units))))
        }
        for (units in listOf(1, 270, 100_000)) with(yields.copy(unitsYielded = units)).validate()
        assertEquals(with(yields), with(yields).typed())
    }

    /**
     * O rendimento vai inteiro para a OS, sem virar 0,003704 antes: a Produção divide as placas por 270 só no fim, e a tinta sai
     * na fração exata, sem reservar o galão inteiro.
     */
    @Test fun theYieldReachesTheOrderWithoutTheWholeUnit() {
        val paintYield = line(paint, "1").copy(perUnit = null, unitsYielded = 270, step = "Pintura")
        val yields = sheet.copy(materials = listOf(line(raw, "1"), paintYield))
        val published = snapshot(yields).production(1, "PL")
        assertEquals(PublishedInput(paint.id, "Pintura", piecesPerPlate = 270), published.pieces.single().inputs.last())
        assertEquals(
            PublishedRequirement(
                paint.id,
                "Tinta branca",
                liter.id,
                "L",
                Quantity.of("0.003704".toBigDecimal()),
                listOf(PublishedCut(1, 270)),
                Quantity.ZERO,
            ),
            published.materials.last(),
        )
    }

    @Test fun thePaintedPlateNamesItsReferencesAndMinutes() {
        sheet.validate()
        assertEquals(setOf(raw.id, plate.id, paint.id, liter.id), sheet.references())
        val twoSteps = sheet.copy(steps = listOf(RouteStep("Lixamento"), RouteStep("Pintura")))
        assertEquals(listOf("Lixamento", "Pintura"), twoSteps.minutesPerUnit().keys.toList())
        assertEquals(listOf(BigDecimal.ZERO, "10".toBigDecimal()), twoSteps.minutesPerUnit().values.toList())
    }

    @Test fun anIntermediateProductNeedsARawMaterialAndAStep() {
        assertEquals("Inclua um insumo", problem(sheet.copy(materials = emptyList())))
        val steps = "Inclua de 1 a ${SheetLimits.STEPS} etapas"
        assertEquals(steps, problem(sheet.copy(steps = emptyList(), stageMinutes = emptyMap())))
        val many = (1..SheetLimits.STEPS).map { RouteStep("Etapa $it") }
        sheet.copy(steps = many, stageMinutes = emptyMap()).validate()
        assertEquals(steps, problem(sheet.copy(steps = many + RouteStep("Etapa extra"), stageMinutes = emptyMap())))
    }

    @Test fun aRawMaterialIsNotRepeatedAndItsQuantityFitsTheStock() {
        assertEquals("Insumo repetido", problem(sheet.copy(materials = sheet.materials + line(raw, "2"))))
        for (value in listOf("0.000001", "999999999999.999999")) {
            sheet.copy(materials = listOf(line(raw, "1"), line(paint, value))).validate()
        }
        for (value in listOf("0", "-1", "0.0000001", "1000000000000")) {
            assertEquals(
                "Insumo 2: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais",
                problem(sheet.copy(materials = listOf(line(raw, "1"), line(paint, value)))),
            )
        }
        val lines = (1..SheetLimits.LINES).map { IntermediateProductMaterial(UUID.randomUUID(), plate.id, BigDecimal.ONE) }
        sheet.copy(materials = lines).validate()
        val more = lines + IntermediateProductMaterial(UUID.randomUUID(), plate.id, BigDecimal.ONE)
        assertEquals("Use no máximo ${SheetLimits.LINES} insumos na ficha", problem(sheet.copy(materials = more)))
    }

    @Test fun theStepsFollowTheRouteRules() {
        assertEquals("Produto intermediário: use nomes de etapa com até 80 caracteres", problem(sheet.copy(steps = listOf(RouteStep("")))))
        assertEquals(
            "Produto intermediário: use nomes de etapa com até 80 caracteres",
            problem(sheet.copy(steps = listOf(RouteStep("P".repeat(81))))),
        )
        assertEquals(
            "Produto intermediário: use nomes de etapa com até 80 caracteres",
            problem(sheet.copy(steps = listOf(RouteStep(" Pintura")))),
        )
        sheet.copy(steps = listOf(RouteStep("P".repeat(80))), stageMinutes = emptyMap()).validate()
        assertEquals(
            "Produto intermediário: etapa repetida no roteiro",
            problem(sheet.copy(steps = listOf(RouteStep("Pintura"), RouteStep("Pintura")))),
        )
        val time = "Tempo de etapa inválido: até 100000 minutos com duas casas"
        assertEquals(time, problem(sheet.copy(stageMinutes = mapOf("Corte" to BigDecimal.ONE))))
        assertEquals(time, problem(sheet.copy(stageMinutes = mapOf("Pintura" to "-1".toBigDecimal()))))
        assertEquals(time, problem(sheet.copy(stageMinutes = mapOf("Pintura" to "100000.000001".toBigDecimal()))))
        assertEquals(time, problem(sheet.copy(stageMinutes = mapOf("Pintura" to "0.0000001".toBigDecimal()))))
        sheet.copy(stageMinutes = mapOf("Pintura" to BigDecimal.ZERO)).validate()
        sheet.copy(stageMinutes = mapOf("Pintura" to "100000".toBigDecimal())).validate()
    }

    @Test fun thePublishedCopyKeepsTheRegistrationsInForce() {
        val copy = snapshot(sheet)
        assertSame(painted, copy.intermediateProduct)
        assertSame(sheet, copy.sheet)
        assertEquals(listOf(MaterialNames(raw, plate, category), MaterialNames(paint, liter, category)), copy.materials)
    }

    /**
     * ADR 0027: o produto intermediário leva matéria-prima e outro produto intermediário, com quantidade ou rendimento, na etapa marcada. A peça não
     * entra, e ele não leva a si mesmo; o ciclo por outra ficha é da publicação ([Composition.requireAcyclic]).
     */
    @Test fun anIntermediateProductIsMadeOfRawMaterialsAndOtherIntermediateProducts() {
        val green = material("PVP", "Placa verde pintada", plate, intermediateProduct = true)
        val layered = sheet.copy(materials = listOf(line(painted, "1"), line(paint, "0.1")))
        val copy = IntermediateProductSnapshot.of(green, layered, found + (green.id to green))
        assertEquals(listOf(painted, paint), copy.materials.map { it.material })
        assertEquals(listOf(painted.id, paint.id), copy.production(1, "PL").materials.map { it.materialId })
        val itself = assertThrows<DomainError.Invalid> { snapshot(sheet.copy(materials = listOf(line(raw, "1"), line(painted, "1")))) }
        assertEquals("A ficha não pode consumir o material que ela mesma produz", itself.message)
        for (other in listOf(part.id, UUID.randomUUID())) {
            val unknown = sheet.copy(materials = listOf(IntermediateProductMaterial(other, plate.id, BigDecimal.ONE)))
            assertEquals("Cadastro ausente: material", assertThrows<DomainError.NotFound> { snapshot(unknown) }.message)
        }
        assertThrows<DomainError.Invalid> { snapshot(sheet.copy(steps = emptyList(), stageMinutes = emptyMap())) }
    }

    @Test fun theUnitIsTheRegisteredOneAndEverythingIsActive() {
        val wrong = sheet.copy(materials = listOf(line(raw, "1"), IntermediateProductMaterial(paint.id, plate.id, BigDecimal.ONE)))
        assertEquals("Insumo 2: confira a unidade", assertThrows<DomainError.Invalid> { snapshot(wrong) }.message)
        fun inactive(item: Item) = found + (item.id to item.copy(value = item.value.copy(active = false)))
        assertEquals("Cadastro inativo: TB", assertThrows<DomainError.Invalid> { snapshot(sheet, inactive(paint)) }.message)
        assertEquals("Cadastro inativo: L", assertThrows<DomainError.Invalid> { snapshot(sheet, inactive(liter)) }.message)
        val stopped = painted.copy(value = painted.value.copy(active = false))
        val error = assertThrows<DomainError.Invalid> { IntermediateProductSnapshot.of(stopped, sheet, found) }
        assertEquals("Cadastro inativo: PBP", error.message)
    }

    @Test fun onlyAClassifiedIntermediateProductHasAnIntermediateProductSheet() {
        assertSame(painted, painted.asIntermediateProduct())
        for (other in listOf(raw, part, null)) {
            assertEquals(
                "Cadastro ausente: produto intermediário",
                assertThrows<DomainError.NotFound> {
                    other.asIntermediateProduct()
                }.message,
            )
        }
    }

    /** O rascunho da ficha do produto intermediário segue a revisão do rascunho da ficha do produto. */
    @Test fun theIntermediateProductDraftKeepsTheRevisionRules() {
        val draft = IntermediateProductDraft(UUID.randomUUID(), 3, sheet)
        val next = sheet.copy(stageMinutes = emptyMap())
        assertEquals(IntermediateProductDraft(draft.id, 4, next), draft.edit(3, published = false, next))
        val changed = "O rascunho foi alterado ou já publicado"
        assertEquals(changed, assertThrows<DomainError.Conflict> { draft.edit(2, published = false, next) }.message)
        assertEquals(changed, assertThrows<DomainError.Conflict> { draft.edit(3, published = true, next) }.message)
        draft.requireRevision(3)
        assertEquals("O rascunho foi alterado", assertThrows<DomainError.Conflict> { draft.requireRevision(4) }.message)
    }

    /**
     * Dia na fábrica, A2-25: cada matéria-prima da ficha do produto intermediário sai na etapa marcada em "Consumido em", como os insumos
     * da peça; sem etapa marcada, na primeira. A etapa marcada tem de ser do roteiro.
     */
    @Test fun eachRawMaterialIsConsumedInTheStepMarkedForIt() {
        val route = listOf(RouteStep("Lixamento"), RouteStep("Pintura"))
        val marked = IntermediateProductSheet(listOf(line(raw, "1"), line(paint, "0.15").copy(step = "Pintura")), route)
        val inputs = listOf(
            PublishedInput(raw.id, "Lixamento", Quantity.of(BigDecimal.ONE)),
            PublishedInput(paint.id, "Pintura", Quantity.of("0.15".toBigDecimal())),
        )
        assertEquals(inputs, snapshot(marked).production(1, "PL").pieces.single().inputs)
        assertEquals(
            "Insumo 2: em Consumido em, escolha uma etapa do roteiro",
            problem(marked.copy(materials = listOf(line(raw, "1"), line(paint, "0.15").copy(step = "Corte")))),
        )
    }

    /**
     * Composição, 6.1: a OS de produto intermediário lê a ficha publicada como uma ficha de produção, sem produto de mentira: uma peça
     * só, com o nome do produto intermediário, 1 por unidade e as etapas dele, sem peça cadastrada; as matérias-primas por unidade; os
     * minutos por unidade; e o próprio produto intermediário como saída, na unidade dele.
     */
    @Test fun thePublishedIntermediateProductReadsAsAProductionSheet() {
        val published = snapshot(sheet).production(3, "PL")
        assertEquals(PublishedProduct(painted.id, "PBP", "Placa branca pintada", 3, "PL"), published.product)
        // Composição, 7.1: a OS de produto intermediário baixa as matérias-primas na primeira etapa, por unidade.
        val inputs = listOf(
            PublishedInput(raw.id, "Pintura", Quantity.of(BigDecimal.ONE)),
            PublishedInput(paint.id, "Pintura", Quantity.of("0.15".toBigDecimal())),
        )
        assertEquals(listOf(PublishedPiece("Placa branca pintada", 1, listOf(RouteStep("Pintura")), null, inputs)), published.pieces)
        assertEquals(
            listOf(
                PublishedRequirement(raw.id, "Placa MDF crua 2,5 mm", plate.id, "PL", Quantity.of(BigDecimal.ONE)),
                PublishedRequirement(paint.id, "Tinta branca", liter.id, "L", Quantity.of("0.15".toBigDecimal())),
            ),
            published.materials,
        )
        assertEquals(mapOf("Pintura" to Quantity.of(BigDecimal.TEN)), published.stageMinutes)
        assertEquals(PublishedOutput(painted.id, "PBP", "Placa branca pintada", plate.id, "PL"), published.output)
    }
}
