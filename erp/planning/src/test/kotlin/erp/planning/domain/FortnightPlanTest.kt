package erp.planning.domain

import erp.engineering.api.CompositionInput
import erp.engineering.api.ItemComposition
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedBundleLine
import erp.engineering.api.PublishedOutput
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.planning.api.DaySale
import erp.planning.api.Direction
import erp.planning.api.FortnightItem
import erp.planning.api.Source
import erp.production.api.OrderOutput
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.Quantity
import erp.stock.api.StockMaterial
import erp.stock.api.planning.ItemUse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A análise da quinzena montada das fichas, das vendas, das saídas e dos saldos: as cinco áreas e a ordem de cada uma. */
@Tag("unit")
class FortnightPlanTest {
    private val kit = UUID(0, 1)
    private val kunai = UUID(0, 2)
    private val bandana = UUID(0, 3)
    private val blade = UUID(0, 4)
    private val board = UUID(0, 5)
    private val mdf = UUID(0, 6)
    private val box = UUID(0, 7)
    private val idle = UUID(0, 8)
    private val legacy = UUID(0, 9)
    private val unit = UUID(0, 10)
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val window = Window(LocalDate.of(2026, 12, 21))
    private val asOf = Instant.parse("2026-12-21T15:00:00Z")

    private fun q(text: String) = Quantity.of(BigDecimal(text))

    private fun sheet(id: UUID, name: String, pieces: List<PublishedPiece> = emptyList(), lines: List<PublishedBundleLine> = emptyList()) =
        ProductionSheet(PublishedProduct(id, "C-$name", name, 1), pieces, emptyList(), emptyMap(), bundleLines = lines)

    private fun material(id: UUID, name: String, unitCode: String) = StockMaterial(id, "M-$name", name, unit, unitCode, true)

    private fun composition(item: UUID, input: UUID, perUnit: String) =
        ItemComposition(item, 1, listOf(CompositionInput(input, "I", "Insumo", unit, "pl", q(perUnit))), emptyMap())

    private fun input() = FortnightInput(
        window,
        zone,
        listOf(DaySale(kit, window.today, 2), DaySale(kunai, window.today, 4), DaySale(kunai, window.first.minusDays(1), 9)),
        listOf(ItemUse(mdf, Instant.parse("2026-12-10T15:00:00Z"), q("3"))),
        listOf(
            sheet(
                kit,
                "Kit Ninja",
                lines = listOf(PublishedBundleLine(kunai, "P", "Kunai", 2), PublishedBundleLine(bandana, "B", "Bandana", 1)),
            )
                .copy(direct = mapOf(box to q("1"))),
            sheet(kunai, "Kunai", listOf(PublishedPiece("Lâmina", 1, emptyList(), blade), PublishedPiece("Cabo antigo", 1, emptyList()))),
            sheet(legacy, "Formato antigo").copy(output = PublishedOutput(board, "B", "Placa pintada", unit, "pl")),
        ),
        mapOf(blade to composition(blade, board, "0.25"), board to composition(board, mdf, "1")),
        listOf(
            material(mdf, "MDF", "pl"),
            material(box, "Caixa", "un"),
            material(board, "Placa pintada", "pl"),
            material(idle, "Parado", "kg"),
        ),
        setOf(board),
        mapOf(kit to q("3"), kunai to q("5"), bandana to q("10"), blade to q("2"), board to q("1")),
        mapOf(kunai to q("4"), board to q("2")),
    )

    private fun List<FortnightItem>.plan() = map { listOf(it.name, it.demand.toString(), it.suggestion.toString()) }

    @Test fun theFiveAreasFollowTheCascade() {
        val view = fortnight(input(), asOf)
        assertEquals(listOf(window.first, window.today, window.next), listOf(view.from, view.until, view.next))
        assertEquals(Instant.parse("2026-12-22T03:00:00Z"), view.expiresAt)
        assertEquals(asOf, view.asOf)
        assertEquals(listOf(listOf("Kit Ninja", "8", "5")), view.bundles.plan())
        assertEquals(listOf(listOf("Kunai", "25", "16"), listOf("Bandana", "5", "0")), view.products.plan())
        assertEquals(listOf(listOf("Lâmina", "16", "14")), view.parts.plan())
        assertEquals(listOf(listOf("Placa pintada", "3.5", "1")), view.intermediateProducts.plan())
        assertEquals(listOf(listOf("Caixa", "5", "5"), listOf("MDF", "1", "1")), view.materials.plan())
    }

    @Test fun eachAreaCarriesWhatItsTableShows() {
        val view = fortnight(input(), asOf)
        val bundle = view.bundles.single()
        assertEquals(listOf(Source(kunai, "Kunai", q("2")), Source(bandana, "Bandana", q("1"))), bundle.lines)
        assertEquals(listOf(q("8"), q("3"), q("0")), listOf(bundle.forecast, bundle.free, bundle.inProduction))
        val product = view.products.first()
        assertEquals(listOf(q("4"), q("15"), q("4")), listOf(product.total, product.forecast, product.inProduction))
        assertEquals(listOf(Source(kit, "Kit Ninja", q("10"))), product.sources)
        assertEquals(Direction.UP, product.trend.direction)
        assertNull(product.unit)
        val part = view.parts.single()
        assertEquals(listOf(Source(kunai, "Kunai", q("16"))), part.sources)
        assertNull(part.forecast)
        assertNull(part.inProduction)
        val intermediateProduct = view.intermediateProducts.single()
        assertEquals(
            listOf("pl", "2", "1"),
            listOf(intermediateProduct.unit, intermediateProduct.inProduction.toString(), intermediateProduct.free.toString()),
        )
        val wood = view.materials.last()
        assertEquals(q("3"), wood.daily[3])
        assertEquals(q("3"), wood.total)
        assertEquals(Direction.DOWN, wood.trend.direction)
        assertNull(wood.inProduction)
        assertEquals(listOf(Source(board, "Placa pintada", q("1"))), wood.sources)
    }

    @Test fun anItemWithoutOutflowOrDemandStaysOut() {
        val view = fortnight(input().copy(sales = emptyList(), uses = emptyList()), asOf)
        assertEquals(emptyList<FortnightItem>(), view.bundles + view.products + view.parts + view.intermediateProducts + view.materials)
    }

    @Test fun upToDateItemsFollowByName() {
        val calm = input().copy(free = input().free + (kunai to q("99")))
        assertEquals(listOf("Bandana", "Kunai"), fortnight(calm, asOf).products.map { it.name })
    }

    /** A mesma peça em duas linhas da ficha, e o mesmo produto em duas linhas do kit, somam. */
    @Test fun repeatedLinesAddUp() {
        val blades = List(2) { PublishedPiece("Lâmina", 1, emptyList(), blade) }
        val lines = List(2) { PublishedBundleLine(kunai, "P", "Kunai", 1) }
        val single = FortnightInput(
            window,
            zone,
            listOf(DaySale(kit, window.today, 1)),
            emptyList(),
            listOf(sheet(kit, "Kit Ninja", lines = lines), sheet(kunai, "Kunai", blades)),
            emptyMap(),
            emptyList(),
            emptySet(),
            emptyMap(),
            emptyMap(),
        )
        val view = fortnight(single, asOf)
        assertEquals(listOf(q("4"), q("8"), q("16")), listOf(view.bundles, view.products, view.parts).map { it.single().demand })
    }

    private fun order(product: UUID, quantity: Int, output: OrderOutput? = null) = OrderView(
        UUID.randomUUID(), 1, product, "P", "Produto", 1, quantity, Instant.EPOCH, Instant.EPOCH, emptyList(), emptyList(),
        output = output, status = OrderStatus.RELEASED,
    )

    @Test fun ordersStillDeliverWhatTheyHaveNotReceived() {
        val first = order(kunai, 10)
        val second = order(kunai, 5)
        val done = order(kit, 3)
        val intermediate = order(legacy, 8, OrderOutput(board, "B", "Placa pintada", unit, "pl"))
        val untouched = order(legacy, 3, OrderOutput(board, "B", "Placa pintada", unit, "pl"))
        val open = inProduction(
            listOf(first, second, done, intermediate, untouched),
            mapOf(first.id to 4, done.id to 5),
            mapOf(intermediate.id to 6L),
        )
        assertEquals(mapOf(kunai to q("11"), kit to q("0"), board to q("5")), open)
    }
}
