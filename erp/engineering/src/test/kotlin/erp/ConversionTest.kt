package erp

import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Conversion
import erp.engineering.domain.DirectMaterial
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
import erp.engineering.domain.PublishedPartSheet
import erp.engineering.domain.RouteChoice
import erp.engineering.domain.Sheet
import erp.engineering.domain.StockOutput
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

/**
 * Composição, 4.7: a conversão assistida propõe, do produto no formato antigo, a ficha de cada peça com o roteiro e o corte da
 * linha, mostra os roteiros diferentes da mesma peça noutros produtos e leva os itens diretos para a escolha do cliente.
 */
private const val MISSING = "Mande a ficha de cada peça com roteiro na linha que não tem ficha publicada, e só de peças com roteiro"

@Tag("unit")
class ConversionTest {
    private val category = Item(UUID.randomUUID(), Kind.CATEGORY, ItemInput("MAD", "Madeira"))
    private val plate = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("PL", "Placa", dimension = "contagem"))
    private val box = Item(UUID.randomUUID(), Kind.UNIT, ItemInput("CX", "Caixa", dimension = "contagem"))
    private val board = material("PBP", "Placa branca pintada", plate)
    private val carton = material("CX-K", "Caixa do kit", box)
    private val chalet = Item(UUID.randomUUID(), Kind.PART, ItemInput("CHA", "Chalé A Branca"))
    private val house = Item(UUID.randomUUID(), Kind.PART, ItemInput("CAS", "Casinha Branca"))
    private val village = product("VN2", "Vila Natalina 2")
    private val found = listOf(category, plate, box, board, carton, chalet, house, village).associateBy { it.id }

    private fun material(code: String, name: String, unit: Item) =
        Item(UUID.randomUUID(), Kind.MATERIAL, ItemInput(code, name, categoryId = category.id, unitId = unit.id))

    private fun product(code: String, name: String) = Item(UUID.randomUUID(), Kind.PRODUCT, ItemInput(code, name))

    private fun published(product: Item, sheet: Sheet): PublicationSnapshot {
        val items = found + (product.id to product)
        return PublicationSnapshot.of(product, sheet) { id, kind -> CatalogRules.pick(items, id, kind) }
    }

    /** O Chalé na linha da Vila: 3 por kit, corte de 6,6 min a 33 por placa e 2 min de montagem por kit. */
    private val routed = PieceLine(
        chalet.id,
        3,
        listOf(RouteStep("Corte Laser"), RouteStep("Montagem")),
        "2.5".toBigDecimal(),
        piecesPerPlate = 33,
        minutesPerCut = "6.6".toBigDecimal(),
        stageMinutes = mapOf("Montagem" to 2.toBigDecimal()),
    )

    /** A Vila no formato antigo: o Chalé com roteiro, a Casinha já pela ficha dela e a caixa como item direto. */
    private val old = Sheet(listOf(routed, PieceLine(house.id, 2)), listOf(MaterialLine(carton.id, box.id, BigDecimal.ONE)))

    private val chaletSheet = PartSheet(
        emptyList(),
        listOf(RouteStep("Corte Laser"), RouteStep("Montagem")),
        mapOf("Montagem" to "0.67".toBigDecimal()),
        "2.5".toBigDecimal(),
        33,
        "6.6".toBigDecimal(),
    )

    private fun withBoard(sheet: PartSheet) = sheet.copy(inputs = listOf(PartInput(board.id, plate.id, plate = true)))

    /**
     * A linha vira a ficha da peça: o mesmo roteiro e o mesmo corte, e os minutos por kit ÷ a quantidade, com a precisão cheia
     * arredondada só no fim, nas duas casas do campo digitado (ADR 0016). O corte por peça fica igual ao da linha: 6,6 ÷ 66 =
     * 0,1 min. O material da etapa também, nas quatro casas da quantidade de material (ADR 0018): 0,25 por kit de 3 peças dá
     * 0,0833 por peça.
     */
    @Test fun aRoutedLineBecomesAPartSheetWithTheMinutesPerPiece() {
        val sheet = Conversion.partSheet(routed)
        assertEquals(chaletSheet, sheet)
        val perKit = sheet.minutesPerPiece().mapValues { it.value * 3.toBigDecimal() }
        assertEquals(0, routed.minutesPerKit().getValue("Corte Laser").compareTo(perKit.getValue("Corte Laser")))
        val single = routed.copy(quantity = 1, stageMinutes = mapOf("Montagem" to "0.4".toBigDecimal()))
        assertEquals(mapOf("Montagem" to "0.40".toBigDecimal()), Conversion.partSheet(single).stageMinutes)
        val glue = StepParameter(ParameterKind.MATERIAL, "Cola", materialId = board.id, unitId = plate.id, quantity = "0.25".toBigDecimal())
        val glued = routed.copy(steps = listOf(RouteStep("Corte Laser"), RouteStep("Montagem", parameters = listOf(glue))))
        assertEquals(listOf(PartInput(board.id, plate.id, "0.0833".toBigDecimal(), "Montagem")), Conversion.partSheet(glued).inputs)
    }

    /**
     * A ficha antiga que só guarda as peças por corte não tem peças por placa: o corte por peça (minutos por corte ÷ peças por
     * corte) vai para os minutos da etapa de corte, e a espessura fica.
     */
    @Test fun aLegacyCutByPiecesPerCutBecomesTheMinutesOfTheCuttingStep() {
        val legacy =
            PieceLine(
                chalet.id,
                2,
                listOf(RouteStep("Pintura"), RouteStep("Corte")),
                "3".toBigDecimal(),
                piecesPerCut = 9,
                minutesPerCut = 3.toBigDecimal(),
            )
        val sheet = Conversion.partSheet(legacy.copy(stageMinutes = mapOf("Pintura" to 1.toBigDecimal())))
        assertEquals(mapOf("Pintura" to "0.50".toBigDecimal(), "Corte" to "0.33".toBigDecimal()), sheet.stageMinutes)
        assertEquals(listOf("3".toBigDecimal(), null, null), listOf(sheet.thicknessMm, sheet.piecesPerPlate, sheet.minutesPerCut))
        val uncut = Conversion.partSheet(legacy.copy(minutesPerCut = null))
        assertEquals(emptyMap<String, BigDecimal>(), uncut.stageMinutes)
    }

    /**
     * A proposta lista só as peças com roteiro na linha. De outros produtos entram os roteiros diferentes da mesma peça, um
     * de cada; o igual, o da peça já pela ficha dela e o do próprio produto ficam de fora. Os itens diretos vêm com os nomes.
     */
    @Test fun theProposalShowsTheRoutedPartsTheOtherRoutesAndTheDirectItems() {
        val snapshot = published(village, old)
        val painting = routed.copy(
            steps = listOf(RouteStep("Corte Laser"), RouteStep("Pintura")),
            stageMinutes = mapOf("Pintura" to 6.toBigDecimal()),
        )
        val (castle, twin, newer, again) = listOf("Castelo", "Gêmeo", "Novo", "Castelo 2").map { product(it.take(3), it) }
        val others = listOf(
            4 to published(castle, Sheet(listOf(painting), emptyList())),
            1 to published(twin, Sheet(listOf(routed), emptyList())),
            2 to published(newer, Sheet(listOf(PieceLine(chalet.id, 1)), emptyList())),
            3 to published(again, Sheet(listOf(painting), emptyList())),
            7 to snapshot,
        )
        val proposal = Conversion.propose(snapshot, 7, others, emptyMap())
        assertEquals(7, proposal.version)
        val part = proposal.parts.single()
        assertEquals(listOf(chalet.id, "Chalé A Branca", 3), listOf(part.partId, part.name, part.quantity))
        assertEquals(chaletSheet, part.sheet)
        val choice = RouteChoice(castle.id, "Castelo", 4, Conversion.partSheet(painting))
        assertEquals(listOf(choice), part.alternatives)
        assertEquals(listOf("Castelo", 4), part.alternatives.map { listOf(it.productName, it.version) }.single())
        assertEquals(listOf(DirectMaterial(carton.id, "CX-K", "Caixa do kit", "CX", BigDecimal.ONE)), proposal.materials)
        assertEquals(listOf("CX-K", "Caixa do kit", "CX"), proposal.materials.single().let { listOf(it.code, it.name, it.unitCode) })
    }

    /**
     * A nova ficha do produto aponta cada linha com roteiro para a ficha da peça, deixa a linha que já era pela ficha como
     * estava e guarda dos itens diretos só os mantidos; o destino da produção continua o mesmo.
     */
    @Test fun theConvertedSheetPointsEachRoutedLineToThePartSheetAndKeepsTheChosenDirectItems() {
        val output = StockOutput(board.id, plate.id)
        val snapshot = published(village, old.copy(output = output))
        val drafted = mapOf(chalet.id to withBoard(chaletSheet))
        val kept = Conversion.converted(snapshot, drafted, setOf(carton.id))
        assertEquals(Sheet(listOf(PieceLine(chalet.id, 3), PieceLine(house.id, 2)), old.materials, output), kept)
        val distributed = Conversion.converted(
            snapshot,
            mapOf(chalet.id to chaletSheet.copy(inputs = listOf(PartInput(carton.id, box.id, BigDecimal.ONE)))),
            emptySet(),
        )
        assertEquals(emptyList<MaterialLine>(), distributed.materials)
    }

    /** Sem linha com roteiro não há o que converter; a ficha de cada peça com roteiro vem, e só ela. */
    @Test fun onlyARoutedProductIsConvertedAndEveryRoutedPartGetsASheet() {
        val converted = published(village, Sheet(listOf(PieceLine(house.id, 2)), emptyList()))
        val done = assertThrows<DomainError.Conflict> { Conversion.converted(converted, emptyMap(), emptySet()) }
        assertEquals("O produto já é feito pelas fichas das peças", done.message)
        val snapshot = published(village, old)
        val message = MISSING
        listOf(emptyMap(), mapOf(chalet.id to chaletSheet, house.id to chaletSheet)).forEach { drafted ->
            assertEquals(message, assertThrows<DomainError.Invalid> { Conversion.converted(snapshot, drafted, setOf(carton.id)) }.message)
        }
    }

    /**
     * A peça que já tem ficha publicada a oferece como opção (correção 1): uma peça é a mesma em qualquer produto. Escolhida, a
     * linha aponta para ela sem rascunho novo, e o item distribuído pode estar nos insumos dela.
     */
    @Test fun aPartWithAPublishedSheetIsOfferedAndUsedWithoutANewDraft() {
        val publishedChalet = withBoard(chaletSheet).copy(inputs = listOf(PartInput(carton.id, box.id, BigDecimal.ONE)))
        val latest = PartVersion(2, PartSnapshot.of(chalet, publishedChalet, found))
        val snapshot = published(village, old)
        val proposal = Conversion.propose(snapshot, 7, emptyList(), mapOf(chalet.id to latest))
        assertEquals(PublishedPartSheet(2, publishedChalet), proposal.parts.single().published)
        assertEquals(listOf(2), proposal.parts.map { it.published?.version })
        assertEquals(null, Conversion.propose(snapshot, 7, emptyList(), emptyMap()).parts.single().published)
        val kept = Conversion.converted(snapshot, emptyMap(), emptySet(), mapOf(chalet.id to publishedChalet))
        assertEquals(Sheet(listOf(PieceLine(chalet.id, 3), PieceLine(house.id, 2)), emptyList()), kept)
        // Rascunho escolhido explicitamente vale mais que a ficha publicada: a caixa tem de estar nele.
        val drafted = mapOf(chalet.id to withBoard(chaletSheet))
        val refused = assertThrows<DomainError.Invalid> {
            Conversion.converted(snapshot, drafted, emptySet(), mapOf(chalet.id to publishedChalet))
        }
        assertEquals("Distribua Caixa do kit nos insumos de alguma peça ou mantenha como item direto", refused.message)
        // A ficha publicada de uma peça sem roteiro na linha não conta.
        val other = assertThrows<DomainError.Invalid> {
            Conversion.converted(snapshot, emptyMap(), emptySet(), mapOf(house.id to publishedChalet))
        }
        assertEquals(MISSING, other.message)
    }

    /** O item direto que sai do produto tem de entrar na ficha de alguma peça: senão o kit perderia o material. */
    @Test fun aDistributedItemMustGoIntoSomePart() {
        val snapshot = published(village, old)
        val refused =
            assertThrows<DomainError.Invalid> { Conversion.converted(snapshot, mapOf(chalet.id to withBoard(chaletSheet)), emptySet()) }
        assertEquals("Distribua Caixa do kit nos insumos de alguma peça ou mantenha como item direto", refused.message)
    }

    /** A ficha de cada peça é conferida como a da tela da peça, e a recusa diz de qual peça é. */
    @Test fun eachPartSheetIsCheckedAndTheRefusalNamesThePart() {
        val snapshot = Conversion.partSnapshot(chalet, withBoard(chaletSheet), found)
        assertEquals(listOf(board.id), snapshot.materials.map { it.material.id })
        val refused = assertThrows<DomainError.Invalid> { Conversion.partSnapshot(chalet, chaletSheet, found) }
        assertEquals("Chalé A Branca: Inclua um insumo", refused.message)
    }
}
