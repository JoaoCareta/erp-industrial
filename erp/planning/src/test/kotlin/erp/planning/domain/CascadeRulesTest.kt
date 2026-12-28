package erp.planning.domain

import erp.shared.kernel.Quantity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

/** A cascata da quinzena: a venda prevista desce pelas fichas, nível a nível, descontando o estoque de cada um. */
@Tag("unit")
class CascadeRulesTest {
    private val kit = UUID(0, 1)
    private val kunai = UUID(0, 2)
    private val bandana = UUID(0, 3)
    private val blade = UUID(0, 4)
    private val paintedBoard = UUID(0, 5)
    private val mdf = UUID(0, 6)
    private val paint = UUID(0, 7)
    private val box = UUID(0, 8)
    private val unknown = UUID(0, 99)

    private fun q(text: String) = Quantity.of(BigDecimal(text))

    @Test fun cascadeFromBundleToMaterial() {
        val bundle = mapOf(bandana to q("1"), kunai to q("2"), box to q("1"), unknown to q("2"))
        val needs = cascade(
            listOf(
                Node(mdf, free = q("6"), whole = false),
                Node(paint, free = q("0.8"), whole = false),
                Node(box, free = q("10"), whole = false),
                Node(paintedBoard, mapOf(mdf to q("1"), paint to q("0.25")), free = q("4"), whole = true),
                Node(blade, mapOf(paintedBoard to q("0.25")), free = q("20"), whole = true),
                Node(kunai, mapOf(blade to q("1")), free = q("38"), inProduction = q("30"), forecast = q("108"), whole = true),
                Node(bandana, free = q("100"), whole = true),
                Node(kit, bundle, free = q("8"), forecast = q("23"), whole = true),
            ),
        )
        assertEquals(Need(kit, q("23"), emptyMap(), q("15")), needs.getValue(kit))
        assertEquals(Need(kunai, q("138"), mapOf(kit to q("30")), q("70")), needs.getValue(kunai))
        assertEquals(Need(bandana, q("15"), mapOf(kit to q("15")), Quantity.ZERO), needs.getValue(bandana))
        assertEquals(Need(blade, q("70"), mapOf(kunai to q("70")), q("50")), needs.getValue(blade))
        assertEquals(Need(paintedBoard, q("12.5"), mapOf(blade to q("12.5")), q("9")), needs.getValue(paintedBoard))
        assertEquals(Need(mdf, q("9"), mapOf(paintedBoard to q("9")), q("3")), needs.getValue(mdf))
        assertEquals(Need(paint, q("2.25"), mapOf(paintedBoard to q("2.25")), q("1.45")), needs.getValue(paint))
        assertEquals(Need(box, q("15"), mapOf(kit to q("15")), q("5")), needs.getValue(box))
        assertEquals(8, needs.size)
    }

    @Test fun intermediateProductOfIntermediateProductGoesInOrder() {
        val (a, b, c, product) = listOf(UUID(1, 1), UUID(1, 2), UUID(1, 3), UUID(1, 4))
        val needs = cascade(
            listOf(
                Node(c, whole = false),
                Node(b, mapOf(c to q("0.5")), whole = true),
                Node(a, mapOf(b to q("2")), whole = true),
                Node(product, mapOf(a to q("1")), forecast = q("3"), whole = true),
            ),
        )
        assertEquals(q("3"), needs.getValue(a).suggestion)
        assertEquals(q("6"), needs.getValue(b).demand)
        assertEquals(q("6"), needs.getValue(b).suggestion)
        assertEquals(q("3"), needs.getValue(c).suggestion)
    }

    @Test fun stockAboveDemandIsUpToDate() {
        val needs = cascade(
            listOf(
                Node(kunai, mapOf(mdf to q("1")), free = q("50"), forecast = q("10"), whole = true),
                Node(blade, free = q("2"), inProduction = q("10"), forecast = q("5"), whole = true),
                Node(mdf, whole = false),
            ),
        )
        assertEquals(Quantity.ZERO, needs.getValue(kunai).suggestion)
        assertEquals(Quantity.ZERO, needs.getValue(blade).suggestion)
        assertEquals(Need(mdf, Quantity.ZERO, emptyMap(), Quantity.ZERO), needs.getValue(mdf))
    }

    @Test fun sharedInputWaitsForEveryConsumer() {
        val needs = cascade(
            listOf(
                Node(mdf, whole = false),
                Node(kunai, mapOf(mdf to q("1")), forecast = q("2"), whole = true),
                Node(blade, mapOf(mdf to q("2")), forecast = q("3"), whole = true),
            ),
        )
        assertEquals(q("8"), needs.getValue(mdf).demand)
        assertEquals(mapOf(kunai to q("2"), blade to q("6")), needs.getValue(mdf).sources)
        assertEquals(q("8"), needs.getValue(mdf).suggestion)
    }

    @Test fun materialRoundsUpToCents() {
        val needs = cascade(
            listOf(Node(kunai, mapOf(paint to q("1.2625")), forecast = q("1"), whole = true), Node(paint, whole = false)),
        )
        assertEquals(q("1.27"), needs.getValue(paint).suggestion)
        assertEquals(q("1.2625"), needs.getValue(paint).demand)
    }

    @Test fun negativeStockIsBoughtBack() {
        val needs = cascade(listOf(Node(paint, free = q("-2"), forecast = q("1"), whole = false)))
        assertEquals(q("3"), needs.getValue(paint).suggestion)
    }

    @Test fun aCycleIsRefused() {
        assertThrows<IllegalStateException> {
            cascade(listOf(Node(kunai, mapOf(blade to q("1")), whole = true), Node(blade, mapOf(kunai to q("1")), whole = true)))
        }
    }
}
