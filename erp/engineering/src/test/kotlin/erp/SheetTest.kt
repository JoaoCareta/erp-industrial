package erp

import erp.engineering.domain.BundleLine
import erp.engineering.domain.Composition
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.SheetLimits
import erp.engineering.domain.StockOutput
import erp.engineering.domain.typed
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

@Tag("unit")
class SheetTest {
    private val wheel = PieceLine(UUID.randomUUID(), 2, listOf(RouteStep("corte"), RouteStep("pintura")))

    @Test fun acceptsOrderedStepsAndPositiveQuantities() {
        Sheet(listOf(wheel), emptyList()).validate()
    }

    @Test fun rejectsDuplicateParts() {
        assertThrows(erp.shared.kernel.DomainError::class.java) {
            Sheet(listOf(wheel, wheel.copy(quantity = 1)), emptyList()).validate()
        }
    }

    private val paint =
        StepParameter(
            ParameterKind.MATERIAL,
            "Tinta",
            materialId = UUID.randomUUID(),
            unitId = UUID.randomUUID(),
            quantity = "0.0037".toBigDecimal(),
        )
    private val time = StepParameter(ParameterKind.TIME, "Secagem", minutes = "1.25".toBigDecimal())
    private val typedLine =
        wheel.copy(
            steps = listOf(RouteStep("corte"), RouteStep("pintura", parameters = listOf(time, paint))),
        )
    private val typedSheet =
        Sheet(
            listOf(typedLine),
            listOf(MaterialLine(UUID.randomUUID(), UUID.randomUUID(), "0.0037".toBigDecimal())),
            productSteps = typedLine.steps,
        )

    /**
     * ADR 0016: o que a pessoa digita na ficha tem no máximo duas casas (tempo e número da etapa e o tempo
     * antigo); a ficha salva antes, com seis casas, segue válida para publicar. A quantidade de material tem quatro (ADR 0018).
     */
    @Test fun whatIsTypedInTheSheetTakesAtMostTwoPlaces() {
        assertEquals(typedSheet, typedSheet.typed())
        val tooPrecise = "0.125".toBigDecimal()
        val line = typedLine
        for (bad in listOf(
            typedSheet.copy(pieces = listOf(line.copy(stageMinutes = mapOf("pintura" to tooPrecise)))),
            typedSheet.copy(
                pieces = listOf(line.copy(steps = listOf(RouteStep("corte", parameters = listOf(time.copy(minutes = tooPrecise)))))),
            ),
            typedSheet.copy(productSteps = listOf(RouteStep("embalagem", parameters = listOf(coats(tooPrecise.toPlainString()))))),
        )) {
            bad.validate()
            assertEquals("Informe no máximo 2 casas decimais", assertThrows(DomainError.Invalid::class.java) { bad.typed() }.message)
        }
    }

    /**
     * ADR 0018: a quantidade do item direto e a do material da etapa, na peça e no produto, aceitam quatro casas (1 GL de tinta
     * para 270 placas, 0,0037 GL por placa); a quinta tem a recusa própria.
     */
    @Test fun theMaterialOfTheSheetTakesFourPlaces() {
        val tooPrecise = "0.00375".toBigDecimal()
        val painted = listOf(RouteStep("embalagem", parameters = listOf(paint.copy(quantity = tooPrecise))))
        for (bad in listOf(
            typedSheet.copy(materials = typedSheet.materials.map { it.copy(quantity = tooPrecise) }),
            typedSheet.copy(productSteps = painted),
            typedSheet.copy(pieces = listOf(typedLine.copy(steps = listOf(RouteStep("corte")) + painted))),
        )) {
            bad.validate()
            assertEquals("Informe no máximo 4 casas decimais", assertThrows(DomainError.Invalid::class.java) { bad.typed() }.message)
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

    @Test fun limitsAreInclusiveAndErrorsNameThePosition() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        val other = wheel.copy(partId = UUID.randomUUID())
        Sheet(listOf(wheel.copy(quantity = 1, stageMinutes = mapOf("pintura" to 0.toBigDecimal()))), emptyList()).validate()
        assertEquals(
            "Peça 2: confira a quantidade e use de 1 a 50 etapas",
            problem(Sheet(listOf(wheel, other.copy(quantity = 0)), emptyList())),
        )
        val times = mapOf("corte" to 1.toBigDecimal(), "pintura" to (-1).toBigDecimal())
        assertEquals(
            "Tempo de etapa inválido: até 100000 minutos com duas casas",
            problem(Sheet(listOf(wheel.copy(stageMinutes = times)), emptyList())),
        )
        val materials = listOf("1", "0").map { MaterialLine(UUID.randomUUID(), UUID.randomUUID(), it.toBigDecimal()) }
        assertEquals(
            "Material 2: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais",
            problem(Sheet(listOf(wheel), materials)),
        )
        assertEquals("Inclua uma peça", problem(Sheet(emptyList(), emptyList())))
    }

    /**
     * Composição, 4.1: a linha sem roteiro é a peça pela ficha publicada dela, só com a quantidade por kit; etapas e minutos
     * vêm da ficha da peça. A linha com roteiro é a do formato antigo e continua valendo, inclusive ao lado da outra.
     */
    @Test fun aPieceWithoutRouteFollowsItsPartSheet() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        val chalet = PieceLine(UUID.randomUUID(), 1)
        Sheet(listOf(chalet, wheel), emptyList()).validate()
        Sheet(listOf(chalet.copy(quantity = 100_000)), emptyList()).validate()
        assertFalse(chalet.routed())
        assertTrue(wheel.routed())
        val timed = chalet.copy(stageMinutes = mapOf("Corte" to 1.toBigDecimal()))
        assertEquals("Peça 1: o roteiro vem da ficha da peça", problem(Sheet(listOf(timed), emptyList())))
        val none = Sheet(listOf(wheel, chalet.copy(quantity = 0)), emptyList())
        assertEquals("Peça 2: confira a quantidade e use de 1 a 50 etapas", problem(none))
    }

    @Test fun rejectsBlankSteps() {
        assertThrows(erp.shared.kernel.DomainError::class.java) {
            Sheet(listOf(wheel.copy(steps = listOf(RouteStep("corte"), RouteStep(" ")))), emptyList()).validate()
        }
    }

    /** Auditoria N2, N4 e N9: tetos de tempo, de roteiro e de linhas; sem repetição e sem consumir a própria saída. */
    @Test fun sheetsHaveCeilingsAndNoRepeatedOrSelfConsumedLines() {
        fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message
        fun one(line: PieceLine, materials: List<MaterialLine> = emptyList(), output: StockOutput? = null) =
            Sheet(listOf(line), materials, output)
        one(wheel.copy(steps = (1..50).map { RouteStep("e$it") }, stageMinutes = mapOf("e1" to "100000".toBigDecimal()))).validate()
        one(wheel.copy(steps = listOf(RouteStep("x".repeat(80))))).validate()
        assertEquals(
            "Peça 1: confira a quantidade e use de 1 a 50 etapas",
            problem(
                one(
                    wheel.copy(
                        steps = (1..51).map {
                            RouteStep("e$it")
                        },
                    ),
                ),
            ),
        )
        assertEquals(
            "Peça 1: use nomes de etapa com até 80 caracteres",
            problem(one(wheel.copy(steps = listOf(RouteStep("x".repeat(81)))))),
        )
        assertEquals("Peça 1: use nomes de etapa com até 80 caracteres", problem(one(wheel.copy(steps = listOf(RouteStep("cor\u200Bte"))))))
        assertEquals("Peça 1: etapa repetida no roteiro", problem(one(wheel.copy(steps = listOf(RouteStep("corte"), RouteStep("corte"))))))
        for (time in listOf("100000.000001", "1E+18", "0.0000001")) {
            val message = problem(one(wheel.copy(stageMinutes = mapOf("corte" to time.toBigDecimal()))))
            assertEquals("Tempo de etapa inválido: até 100000 minutos com duas casas", message, time)
        }
        assertEquals("Peça 1: confira a quantidade e use de 1 a 50 etapas", problem(one(wheel.copy(quantity = 100_001))))
        assertEquals(
            "Peça 1: use nomes de etapa com até 80 caracteres",
            problem(one(wheel.copy(steps = listOf(RouteStep("corte"), RouteStep(""))))),
        )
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
     * ADR 0027: a ficha do produto intermediário passa pela mesma trava, porque ele pode levar outro produto intermediário. Com a ficha de C feita de B
     * e a de B feita de A, a de A não leva nem B nem C; a matéria-prima, e o produto intermediário que não leva A, entram.
     */
    @Test fun anIntermediateProductIsNotMadeOfWhatItGoesInto() {
        val (a, b, c, raw) = List(4) { UUID.randomUUID() }
        val feeds = mapOf(a to setOf(b), b to setOf(c), raw to setOf(a, b))
        Composition.requireAcyclic(a, setOf(raw), feeds)
        Composition.requireAcyclic(c, setOf(a, b, raw), feeds)
        for (input in listOf(b, c)) {
            val refused = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) {
                Composition.requireAcyclic(a, setOf(raw, input), feeds)
            }
            assertEquals("A ficha forma um ciclo com outra ficha publicada", refused.message)
        }
    }

    private fun time(minutes: String) = StepParameter(ParameterKind.TIME, "Tempo", minutes = minutes.toBigDecimal())

    private fun consumes(material: UUID, quantity: String, unit: UUID = UUID.nameUUIDFromBytes("un".toByteArray())) =
        StepParameter(ParameterKind.MATERIAL, "Material", materialId = material, unitId = unit, quantity = quantity.toBigDecimal())

    private fun info(text: String) = StepParameter(ParameterKind.INFO, "Nota", text = text)

    private fun coats(value: String) = StepParameter(ParameterKind.NUMBER, "Demãos", value = value.toBigDecimal())

    private fun problem(sheet: Sheet) = assertThrows(erp.shared.kernel.DomainError::class.java) { sheet.validate() }.message

    private fun withStep(step: RouteStep) = Sheet(listOf(wheel.copy(steps = listOf(step))), emptyList())

    @Test fun timeParametersAddToTheStageEachByItsCycle() {
        val welding = wheel.copy(steps = listOf(RouteStep("Solda", parameters = listOf(time("4"), time("1.5")))), quantity = 1)
        assertEquals(0, "5.5".toBigDecimal().compareTo(welding.minutesPerKit().getValue("Solda")))
        val cut = welding.copy(steps = listOf(RouteStep("Solda", parameters = listOf(time("57").copy(every = 10), time("2")))))
        val legacy = cut.copy(stageMinutes = mapOf("Solda" to 50.toBigDecimal()))
        val minutes = listOf(cut, legacy).map { it.minutesPerKit().getValue("Solda").stripTrailingZeros().toPlainString() }
        assertEquals(listOf("7.7", "57.7"), minutes)
    }

    @Test fun anIncompleteMaterialParameterIsRefusedByValidateAndNeverBreaksReferences() {
        val incomplete = StepParameter(ParameterKind.MATERIAL, "Tinta")
        val sheet = withStep(RouteStep("Pintura", parameters = listOf(incomplete)))
        assertEquals(setOf(wheel.partId), sheet.references())
        assertEquals(emptyList<MaterialLine>(), sheet.materialTotals())
        assertEquals("Peça 1: informe material, unidade e uma quantidade positiva na etapa Pintura", problem(sheet))
    }

    @Test fun legacyStageMinutesStillCount() {
        val painting = PieceLine(UUID.randomUUID(), 1, listOf(RouteStep("Pintura")), stageMinutes = mapOf("Pintura" to 3.toBigDecimal()))
        assertEquals(3.toBigDecimal(), painting.minutesPerKit()["Pintura"])
        val both = painting.copy(steps = listOf(RouteStep("Pintura", parameters = listOf(time("2")))))
        assertEquals(0, 5.toBigDecimal().compareTo(both.minutesPerKit().getValue("Pintura")))
    }

    @Test fun sameMaterialInTwoStepsAndTheProductListIsSummed() {
        val paint = UUID.randomUUID()
        val glue = UUID.randomUUID()
        fun piece(quantity: String) =
            wheel.copy(partId = UUID.randomUUID(), steps = listOf(RouteStep("Pintura", parameters = listOf(consumes(paint, quantity)))))
        val unit = UUID.nameUUIDFromBytes("un".toByteArray())
        val sheet = Sheet(
            listOf(piece("0.1"), piece("0.2")),
            listOf(MaterialLine(glue, unit, "1".toBigDecimal()), MaterialLine(paint, unit, "0.05".toBigDecimal())),
            productSteps = listOf(RouteStep("Embalagem", parameters = listOf(consumes(glue, "2")))),
        )
        sheet.validate()
        val totals = sheet.materialTotals()
        assertEquals(listOf(glue, paint), totals.map { it.materialId })
        assertEquals(0, "3".toBigDecimal().compareTo(totals[0].quantity))
        assertEquals(0, "0.35".toBigDecimal().compareTo(totals[1].quantity))
        val mixed = sheet.copy(productSteps = listOf(RouteStep("Embalagem", parameters = listOf(consumes(glue, "2", UUID.randomUUID())))))
        assertEquals("Use a mesma unidade em todas as linhas de um material", problem(mixed))
    }

    @Test fun parameterRules() {
        val paint = UUID.randomUUID()
        fun step(vararg parameters: StepParameter) = RouteStep("Pintura", parameters = parameters.toList())
        withStep(step(time("0.000001"), time("100000"), consumes(paint, "1"), info("x".repeat(80)))).validate()
        withStep(step(*Array(20) { info("n$it") })).validate()
        assertEquals("Peça 1: material repetido na etapa Pintura", problem(withStep(step(consumes(paint, "1"), consumes(paint, "2")))))
        assertEquals("Peça 1: use até 20 parâmetros na etapa Pintura", problem(withStep(step(*Array(21) { info("n$it") }))))
        for (bad in listOf("0", "-1", "100000.000001", "0.0000001")) {
            val message = problem(withStep(step(time(bad))))
            assertEquals("Peça 1: o tempo da etapa Pintura deve ser positivo, até 100000 minutos com duas casas", message, bad)
        }
        assertEquals(
            "Peça 1: o tempo da etapa Pintura deve ser positivo, até 100000 minutos com duas casas",
            problem(withStep(step(StepParameter(ParameterKind.TIME, "Tempo")))),
        )
        for (bad in listOf("", "x".repeat(81), "a\u200Bb")) {
            assertEquals("Peça 1: o informativo da etapa Pintura deve ter de 1 a 80 caracteres", problem(withStep(step(info(bad)))), bad)
        }
        assertEquals(
            "Peça 1: o informativo da etapa Pintura deve ter de 1 a 80 caracteres",
            problem(withStep(step(StepParameter(ParameterKind.INFO, "Nota")))),
        )
        withStep(step(coats("0.01"), coats("100000").copy(name = "Camadas"))).validate()
        for (bad in listOf("0", "-1", "100000.01", "0.0000001")) {
            val message = problem(withStep(step(coats(bad))))
            assertEquals("Peça 1: o número Demãos da etapa Pintura deve ser positivo, até 100000 com duas casas", message, bad)
        }
        assertEquals(
            "Peça 1: o número Demãos da etapa Pintura deve ser positivo, até 100000 com duas casas",
            problem(withStep(step(StepParameter(ParameterKind.NUMBER, "Demãos")))),
        )
        val missing = "Peça 1: informe material, unidade e uma quantidade positiva na etapa Pintura"
        assertEquals(missing, problem(withStep(step(StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = paint, unitId = paint)))))
        assertEquals(missing, problem(withStep(step(consumes(paint, "0")))))
        assertEquals(
            missing,
            problem(withStep(step(StepParameter(ParameterKind.MATERIAL, "Tinta", unitId = paint, quantity = BigDecimal.ONE)))),
        )
        assertEquals(
            missing,
            problem(withStep(step(StepParameter(ParameterKind.MATERIAL, "Tinta", materialId = paint, quantity = BigDecimal.ONE)))),
        )
        for (bad in listOf("", "x".repeat(81))) {
            val named = StepParameter(ParameterKind.INFO, bad, text = "ok")
            assertEquals("Peça 1: use nomes de parâmetro com até 80 caracteres na etapa Pintura", problem(withStep(step(named))), bad)
        }
        val summed =
            Sheet(
                listOf(wheel.copy(steps = listOf(step(consumes(paint, "999999999999"), consumes(UUID.randomUUID(), "1"))))),
                listOf(MaterialLine(paint, UUID.nameUUIDFromBytes("un".toByteArray()), "1".toBigDecimal())),
            )
        assertEquals("Material 1: informe uma quantidade positiva com até 12 inteiros e quatro casas decimais", problem(summed))
    }

    @Test fun productStepsFollowTheSameNameRules() {
        fun product(vararg steps: RouteStep) = Sheet(listOf(wheel), emptyList(), productSteps = steps.toList())
        product(RouteStep("Embalagem"), RouteStep("x".repeat(80))).validate()
        product(*Array(50) { RouteStep("e$it") }).validate()
        assertEquals("Roteiro do produto: use até 50 etapas", problem(product(*Array(51) { RouteStep("e$it") })))
        assertEquals("Roteiro do produto: etapa repetida no roteiro", problem(product(RouteStep("Embalagem"), RouteStep("Embalagem"))))
        for (bad in listOf("", "x".repeat(81), "cor\u200Bte")) {
            assertEquals("Roteiro do produto: use nomes de etapa com até 80 caracteres", problem(product(RouteStep(bad))), bad)
        }
        val tooMany = RouteStep("Embalagem", parameters = List(21) { info("n$it") })
        assertEquals("Roteiro do produto: use até 20 parâmetros na etapa Embalagem", problem(product(tooMany)))
    }

    @Test fun stepMaterialsJoinReferencesAndTheCycleCheck() {
        val (stepMaterial, stepUnit, produced, producedUnit) = List(4) { UUID.randomUUID() }
        val sheet = Sheet(
            listOf(wheel),
            emptyList(),
            StockOutput(produced, producedUnit),
            listOf(RouteStep("Embalagem", parameters = listOf(consumes(stepMaterial, "1", stepUnit)))),
        )
        assertEquals(setOf(wheel.partId, stepMaterial, stepUnit, produced, producedUnit), sheet.references())
        val selfConsuming = sheet.copy(productSteps = listOf(RouteStep("Embalagem", parameters = listOf(consumes(produced, "1")))))
        assertEquals("A ficha não pode consumir o material que ela mesma produz", problem(selfConsuming))
        val error = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) {
            Composition.requireAcyclic(
                sheet,
                mapOf(produced to setOf(UUID.randomUUID()), UUID.randomUUID() to setOf(stepMaterial)).plus(produced to setOf(stepMaterial)),
            )
        }
        assertEquals("A ficha forma um ciclo com outra ficha publicada", error.message)
    }

    @Test fun requireSectorsNamesTheFirstStepWithout() {
        val sheet = Sheet(
            listOf(wheel.copy(steps = listOf(RouteStep("Corte", "s1"), RouteStep("Lixa"), RouteStep("Pintura")))),
            emptyList(),
            productSteps = listOf(RouteStep("Embalagem")),
        )
        val error = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) { sheet.requireSectors { it.sectorId != null } }
        assertEquals("Escolha o setor da etapa Lixa", error.message)
        val product = assertThrows(erp.shared.kernel.DomainError.Conflict::class.java) {
            sheet.copy(pieces = listOf(wheel.copy(steps = listOf(RouteStep("Corte", "s1"))))).requireSectors { it.sectorId != null }
        }
        assertEquals("Escolha o setor da etapa Embalagem", product.message)
        sheet.requireSectors { true }
    }

    private val bandana = BundleLine(UUID.randomUUID(), 1)
    private val shuriken = BundleLine(UUID.randomUUID(), 2)
    private val box = MaterialLine(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.ONE)
    private val bundle =
        Sheet(emptyList(), listOf(box), productSteps = listOf(RouteStep("Embalagem")), bundleLines = listOf(bandana, shuriken))

    private fun bundleProblem(sheet: Sheet) = assertThrows(DomainError::class.java) { sheet.validate(bundle = true) }.message

    /** Kit de produtos (ADR 0028): a ficha do kit leva produtos acabados, matérias-primas e etapas, e cita os produtos. */
    @Test fun aBundleIsMadeOfProductsAndRawMaterials() {
        bundle.validate(bundle = true)
        assertEquals(setOf(bandana.productId, shuriken.productId, box.materialId, box.unitId), bundle.references())
    }

    @Test fun aBundleTakesNoPieceAndAProductTakesNoBundleLine() {
        assertEquals("A ficha do kit leva produtos, não peças", bundleProblem(bundle.copy(pieces = listOf(wheel))))
        assertEquals("Só a ficha do kit leva produtos", problem(Sheet(listOf(wheel), emptyList(), bundleLines = listOf(bandana))))
    }

    /** Sem etapa, a matéria-prima do kit não teria quando baixar e a montagem não passaria pelo Kanban. */
    @Test fun aBundleNeedsAProductAndAStep() {
        assertEquals("Inclua um produto no kit", bundleProblem(bundle.copy(bundleLines = emptyList())))
        assertEquals("Inclua uma etapa no roteiro do kit", bundleProblem(bundle.copy(productSteps = emptyList())))
    }

    @Test fun aBundleLineTakesAPositiveQuantityOnce() {
        assertEquals("Produto repetido", bundleProblem(bundle.copy(bundleLines = listOf(bandana, bandana.copy(quantity = 3)))))
        val none = bundle.copy(bundleLines = listOf(bandana, shuriken.copy(quantity = 0)))
        assertEquals("Produto 2: informe de 1 a ${SheetLimits.PIECES_PER_KIT} por unidade do kit", bundleProblem(none))
        bundle.copy(bundleLines = listOf(bandana.copy(quantity = SheetLimits.PIECES_PER_KIT))).validate(bundle = true)
        val many = bundle.copy(bundleLines = listOf(bandana.copy(quantity = SheetLimits.PIECES_PER_KIT + 1)))
        assertEquals("Produto 1: informe de 1 a ${SheetLimits.PIECES_PER_KIT} por unidade do kit", bundleProblem(many))
    }

    @Test fun aBundleHasNoIntermediate() {
        val output = bundle.copy(output = StockOutput(UUID.randomUUID(), UUID.randomUUID()))
        assertEquals("O kit vai para o estoque de acabados", bundleProblem(output))
    }
}
