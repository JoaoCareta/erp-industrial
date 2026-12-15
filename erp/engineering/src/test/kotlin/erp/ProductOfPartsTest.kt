package erp

import erp.engineering.api.PublishedCut
import erp.engineering.api.PublishedInput
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Composition
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PartInput
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PartSnapshot
import erp.engineering.domain.PartVersion
import erp.engineering.domain.PieceLine
import erp.engineering.domain.PublicationSnapshot
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.math.MathContext
import java.util.UUID

/**
 * Composição, Fase 4: o produto é feito de peças, cada uma pela ficha publicada dela, e de itens diretos. A publicação congela
 * a ficha de cada peça e calcula dela os materiais e os minutos do kit.
 */
@Tag("unit")
class ProductOfPartsTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val plate = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "contagem"))
    private val box = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("CX", "Caixa", dimension = "contagem"))
    private val gram = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("G", "Grama", dimension = "massa"))
    private val painted = material("PBP", "Placa branca pintada", plate)
    private val carton = material("CX-K", "Caixa do kit", box)
    private val glue = material("COLA", "Cola", gram)
    private val chalet = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé A Branca"))
    private val house = Item(UUID.randomUUID(), Kind.PART, ItemInput("CAS", "Casinha Branca"))
    private val product = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput("VN2", "Vila Natalina 2"))
    private val found = listOf(category, plate, box, gram, painted, carton, glue, chalet, house, product).associateBy { it.id }

    private fun material(code: String, name: String, unit: Item) =
        Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput(code, name, categoryId = category.id, unitId = unit.id))

    private fun lookup(id: UUID, kind: Kind) = CatalogRules.pick(found, id, kind)

    /** O Chalé: 33 por placa pintada, corte de 6,6 min (0,1 min por peça), 2 min de montagem e 0,5 g de cola. */
    private val chaletSheet = PartSheet(
        listOf(PartInput(painted.id, plate.id, plate = true), PartInput(glue.id, gram.id, perPiece = "0.5".toBigDecimal())),
        listOf(RouteStep("Corte Laser"), RouteStep("Montagem")),
        mapOf("Montagem" to 2.toBigDecimal()),
        piecesPerPlate = 33,
        minutesPerCut = "6.6".toBigDecimal(),
    )

    /** A Casinha: 49 por placa pintada, corte de 9,8 min (0,1 min por peça). */
    private val houseSheet = PartSheet(
        listOf(PartInput(painted.id, plate.id, plate = true)),
        listOf(RouteStep("Corte Laser")),
        piecesPerPlate = 49,
        minutesPerCut = "9.8".toBigDecimal(),
    )

    private val published = mapOf(
        chalet.id to PartVersion(3, PartSnapshot.of(chalet, chaletSheet, found)),
        house.id to PartVersion(1, PartSnapshot.of(house, houseSheet, found)),
    )

    /** A Vila Natalina 2: 1 Chalé, 2 Casinhas e a caixa como item direto. */
    private val sheet = Sheet(
        listOf(PieceLine(chalet.id, 1), PieceLine(house.id, 2)),
        listOf(MaterialLine(carton.id, box.id, BigDecimal.ONE)),
    )

    private fun BigDecimal.over(divisor: Int) = divide(divisor.toBigDecimal(), MathContext.DECIMAL128)

    /**
     * ADR 0021: a Produtividade lê os minutos de cada etapa pelos índices da OS, por peça nas peças (pela ficha congelada ou pela
     * linha antiga, que guarda o tempo do kit) e por kit no roteiro do produto, que vem no fim; a etapa sem tempo vem com zero.
     */
    @Test fun eachStageHasTheMinutesOfWhatIsReportedInIt() {
        fun minutes(sheet: Sheet) = PublicationSnapshot.of(product, sheet, ::lookup).freezing(published).stepMinutes()
            .map { steps -> steps.map(Quantity::of) }

        fun timed(vararg minutes: String) = minutes.map { Quantity.of(it.toBigDecimal()) }
        val packing =
            RouteStep("Embalagem", parameters = listOf(StepParameter(ParameterKind.TIME, "Embalar", minutes = "4".toBigDecimal())))
        assertEquals(
            listOf(timed("0.1", "2"), timed("0.1"), timed("4", "0")),
            minutes(sheet.copy(productSteps = listOf(packing, RouteStep("Conferência")))),
        )
        val old = PieceLine(
            house.id,
            3,
            listOf(RouteStep("Corte Laser"), RouteStep("Dobra"), RouteStep("Pintura")),
            piecesPerPlate = 49,
            piecesPerCut = 98,
            minutesPerCut = "9.8".toBigDecimal(),
            stageMinutes = mapOf("Dobra" to "6".toBigDecimal()),
        )
        assertEquals(listOf(timed("0.1", "2"), timed("0.1", "2", "0"), timed()), minutes(sheet.copy(pieces = listOf(sheet.pieces[0], old))))
    }

    /**
     * Os materiais do kit são os itens diretos mais a quantidade por kit × o insumo por peça, somados por material, com a
     * precisão cheia (a placa entra como a fração 1/33 + 2/49); os minutos, a quantidade por kit × os minutos por peça.
     */
    @Test fun thePublicationFreezesThePartSheetsAndCalculatesTheKit() {
        val snapshot = PublicationSnapshot.of(product, sheet, ::lookup).freezing(published)
        assertEquals(listOf(3, 1), snapshot.partSheets.map { it.version })
        assertEquals(listOf(chaletSheet, houseSheet), snapshot.partSheets.map { it.snapshot.sheet })
        val kit = snapshot.kitMaterials().associate { it.names.material.id to it.perKit }
        assertEquals(listOf(carton.id, painted.id, glue.id), snapshot.kitMaterials().map { it.names.material.id })
        assertEquals(0, BigDecimal.ONE.compareTo(kit.getValue(carton.id)))
        assertEquals(0, BigDecimal.ONE.over(33).add(2.toBigDecimal().over(49)).compareTo(kit.getValue(painted.id)))
        assertEquals(0, "0.5".toBigDecimal().compareTo(kit.getValue(glue.id)))
        val board = snapshot.kitMaterials()[1].names
        assertEquals(listOf("Placa branca pintada", "PL"), listOf(board.material.value.name, board.unit.value.code))
        val minutes = snapshot.stageMinutes()
        assertEquals(listOf("Corte Laser", "Montagem"), minutes.keys.toList())
        assertEquals(0, "0.3".toBigDecimal().compareTo(minutes.getValue("Corte Laser")))
        assertEquals(0, 2.toBigDecimal().compareTo(minutes.getValue("Montagem")))
        assertEquals(
            listOf(listOf("Corte Laser", "Montagem"), listOf("Corte Laser")),
            sheet.pieces.map { line ->
                snapshot.steps(line).map { it.name }
            },
        )
        assertEquals(listOf("1", "0.071119", "0.5"), snapshot.kitMaterials().map { it.ledger().stripTrailingZeros().toPlainString() })
    }

    /**
     * O roteiro da peça vai à OS com o tempo por kit, como a linha antiga o guarda: o tempo da ficha da peça é por peça e
     * multiplica pelas peças por kit (5 min × 2 Casinhas = 10 min); o Kanban divide pelas peças por kit e mostra o tempo das
     * peças do cartão. Os outros parâmetros e a linha antiga seguem como estão.
     */
    @Test fun thePieceRouteCarriesTheTimePerKit() {
        val note = StepParameter(ParameterKind.INFO, "Cuidado", text = "Pano seco")
        val cleaning =
            RouteStep("Limpeza", parameters = listOf(StepParameter(ParameterKind.TIME, "Tempo", minutes = "2.5".toBigDecimal()), note))
        val timed = houseSheet.copy(steps = houseSheet.steps + cleaning)
        val frozen = published + (house.id to PartVersion(2, PartSnapshot.of(house, timed, found)))
        val snapshot = PublicationSnapshot.of(product, sheet, ::lookup).freezing(frozen)
        val houseRoute = snapshot.steps(sheet.pieces[1])
        assertEquals(listOf(RouteStep("Corte Laser")), houseRoute.dropLast(1))
        assertEquals(listOf("5.0"), houseRoute.last().parameters.mapNotNull { it.minutes?.toPlainString() })
        assertEquals(note, houseRoute.last().parameters.last())
        assertEquals(chaletSheet.steps, snapshot.steps(sheet.pieces[0]))
        val legacy = PieceLine(chalet.id, 3, steps = listOf(cleaning))
        val old = PublicationSnapshot.of(product, Sheet(listOf(legacy), sheet.materials), ::lookup).freezing(published)
        assertEquals(listOf(cleaning), old.steps(legacy))
    }

    /**
     * Composição, 5.3 (decisão 2): a placa do corte de cada peça vai com as peças por kit, as peças por placa e as 2 placas de
     * cada corte, para a OS contar a placa inteira; a parte que não é placa do corte (o item direto, a cola) segue a fração.
     */
    @Test fun theKitTellsWhichMaterialIsTheCuttingPlateOfEachPart() {
        val kit = PublicationSnapshot.of(product, sheet, ::lookup).freezing(published).kitMaterials()
        assertEquals(listOf(listOf(), listOf(PublishedCut(1, 33, 2), PublishedCut(2, 49, 2)), listOf()), kit.map { it.cuts })
        assertEquals(listOf("1", "0", "0.5"), kit.map { it.looseLedger().stripTrailingZeros().toPlainString() })
        val mixed = Sheet(sheet.pieces, listOf(MaterialLine(painted.id, plate.id, "0.25".toBigDecimal())))
        val board = PublicationSnapshot.of(product, mixed, ::lookup).freezing(published).kitMaterials().first()
        val ledgers = listOf(board.looseLedger(), board.ledger()).map { it.stripTrailingZeros().toPlainString() }
        assertEquals(listOf("0.25", "0.321119"), ledgers)
        assertEquals(2, board.cuts.size)
    }

    /**
     * Duas peças na mesma placa, uma pelo bloco do laser e a outra pelo rendimento do insumo: o kit traz o corte das duas e a
     * mesma soma exata por kit que as duas pelo bloco.
     */
    @Test fun thePlateByTheBlockAndThePlateByTheYieldAddUpInTheKit() {
        val free = houseSheet.copy(
            inputs = listOf(PartInput(painted.id, plate.id, piecesPerUnit = 49, unitsPerCycle = 2)),
            piecesPerPlate = null,
            minutesPerCut = null,
        )
        val frozen = published + (house.id to PartVersion(2, PartSnapshot.of(house, free, found)))
        val kit = PublicationSnapshot.of(product, sheet, ::lookup).freezing(frozen).kitMaterials()
        val board = kit.single { it.names.material.id == painted.id }
        assertEquals(listOf(PublishedCut(1, 33, 2), PublishedCut(2, 49, 2)), board.cuts)
        assertEquals(0, board.loose.signum())
        assertEquals(BigDecimal.ONE.over(33).add(2.toBigDecimal().over(49)), board.perKit)
    }

    /**
     * Composição, 7.1: cada peça pela ficha dela leva à OS os insumos com a etapa "Consumido em" — a placa do corte no corte,
     * pelas peças por placa e as 2 placas de cada corte; a cola na etapa marcada, por peça. A linha antiga não tem insumos.
     */
    @Test fun eachPartTellsTheOrderWhatItConsumesAtWhichStep() {
        val glued = chaletSheet.copy(inputs = listOf(chaletSheet.inputs[0], chaletSheet.inputs[1].copy(step = "Montagem")))
        val frozen = mapOf(chalet.id to PartVersion(3, PartSnapshot.of(chalet, glued, found))) + (house.id to published.getValue(house.id))
        val snapshot = PublicationSnapshot.of(product, sheet, ::lookup).freezing(frozen)
        assertEquals(
            listOf(
                listOf(
                    PublishedInput(painted.id, "Corte Laser", null, 33, 2),
                    PublishedInput(glue.id, "Montagem", Quantity.of("0.5".toBigDecimal())),
                ),
                listOf(PublishedInput(painted.id, "Corte Laser", null, 49, 2)),
            ),
            sheet.pieces.map(snapshot::inputs),
        )
        val routed = PieceLine(chalet.id, 2, listOf(RouteStep("Corte"), RouteStep("Pintura")))
        val old = PublicationSnapshot.of(product, sheet.copy(pieces = listOf(routed)), ::lookup).freezing(published)
        assertEquals(emptyList<PublishedInput>(), old.inputs(routed))
    }

    /** Composição, 4.3: a peça sem ficha publicada recusa a publicação do produto, pelo nome dela. */
    @Test fun aPartWithoutPublishedSheetRefusesThePublication() {
        val draft = PublicationSnapshot.of(product, sheet, ::lookup)
        val refused = assertThrows<DomainError.Conflict> { draft.freezing(published - house.id) }
        assertEquals("Publique a ficha da peça Casinha Branca antes de publicar o produto", refused.message)
    }

    /**
     * Composição, 4.8: a prévia do rascunho no editor calcula o kit com as peças que já têm ficha publicada e diz, pelo nome,
     * quais ainda não têm, em vez de recusar como a publicação.
     */
    @Test fun theDraftPreviewLeavesOutThePartsWithoutPublishedSheet() {
        val draft = PublicationSnapshot.of(product, sheet, ::lookup)
        val (kit, pending) = draft.previewing(published - house.id)
        assertEquals(listOf("Casinha Branca"), pending)
        assertEquals(listOf(chalet.id), kit.partSheets.map { it.snapshot.part.id })
        assertEquals(0, BigDecimal.ONE.over(33).compareTo(kit.kitMaterials().single { it.names.material.id == painted.id }.perKit))
        assertEquals(listOf("Corte Laser", "Montagem"), kit.stageMinutes().keys.toList())
        val (all, none) = draft.previewing(published)
        assertEquals(listOf<String>(), none)
        assertEquals(draft.freezing(published), all)
    }

    /** O ciclo entre fichas conta os insumos das peças: a saída que uma peça consome, por outra ficha, fecha o ciclo. */
    @Test fun aCycleCountsTheInputsOfTheParts() {
        val output = StockOutput(carton.id, box.id)
        val producing = PublicationSnapshot.of(product, sheet.copy(materials = emptyList(), output = output), ::lookup).freezing(published)
        val inputs = producing.kitMaterials().map { it.names.material.id }.toSet()
        Composition.requireAcyclic(producing.sheet, mapOf(carton.id to setOf(painted.id)))
        val cycle = assertThrows<DomainError.Conflict> {
            Composition.requireAcyclic(producing.sheet, mapOf(carton.id to setOf(painted.id)), inputs)
        }
        assertEquals("A ficha forma um ciclo com outra ficha publicada", cycle.message)
    }

    /**
     * O formato antigo segue igual: a linha com roteiro não congela ficha de peça, mesmo publicada, e os materiais do kit são
     * os do produto. As duas linhas convivem na mesma ficha.
     */
    @Test fun theOldFormatLineKeepsItsRouteBesideAPartOfItsSheet() {
        val routed =
            PieceLine(chalet.id, 2, listOf(RouteStep("Corte"), RouteStep("Pintura")), stageMinutes = mapOf("Pintura" to 3.toBigDecimal()))
        val old = PublicationSnapshot.of(product, sheet.copy(pieces = listOf(routed)), ::lookup).freezing(published)
        assertEquals(emptyList<PartVersion>(), old.partSheets)
        assertEquals(listOf(carton.id), old.kitMaterials().map { it.names.material.id })
        assertEquals(listOf("Corte", "Pintura"), old.steps(routed).map { it.name })
        assertEquals(0, 3.toBigDecimal().compareTo(old.stageMinutes().getValue("Pintura")))
        val both = sheet.copy(pieces = listOf(routed, PieceLine(house.id, 2)))
        val mixed = PublicationSnapshot.of(product, both, ::lookup).freezing(published)
        assertEquals(listOf(house.id), mixed.partSheets.map { it.snapshot.part.id })
        assertEquals(listOf("Corte", "Pintura", "Corte Laser"), mixed.stageMinutes().keys.toList())
        assertEquals(0, 2.toBigDecimal().over(49).compareTo(mixed.kitMaterials().single { it.names.material.id == painted.id }.perKit))
    }

    /**
     * Merge do #44 no #45: o material das etapas da linha com roteiro e do roteiro do produto entra no kit ao lado do item
     * direto e das fichas das peças, cada um com o nome dele (antes, o kit lia só os itens diretos e trocava os nomes).
     */
    @Test fun theKitTakesTheStepMaterialsOfTheRoutedLineAndOfTheProductRoute() {
        fun uses(material: Item, unit: Item, quantity: String) = StepParameter(
            ParameterKind.MATERIAL,
            material.value.name,
            materialId = material.id,
            unitId = unit.id,
            quantity = quantity.toBigDecimal(),
        )
        val routed = PieceLine(chalet.id, 2, listOf(RouteStep("Corte"), RouteStep("Colagem", parameters = listOf(uses(glue, gram, "3")))))
        val packing = RouteStep("Embalagem", parameters = listOf(uses(carton, box, "1")))
        val withSteps = sheet.copy(pieces = listOf(routed, PieceLine(house.id, 2)), productSteps = listOf(packing))
        val kit = PublicationSnapshot.of(product, withSteps, ::lookup).freezing(published).kitMaterials()
        assertEquals(listOf(carton.id, glue.id, painted.id), kit.map { it.names.material.id })
        assertEquals(listOf("Caixa do kit", "Cola", "Placa branca pintada"), kit.map { it.names.material.value.name })
        assertEquals(listOf("2", "3"), kit.take(2).map { it.perKit.stripTrailingZeros().toPlainString() })
        assertEquals(0, 2.toBigDecimal().over(49).compareTo(kit[2].perKit))
    }
}
