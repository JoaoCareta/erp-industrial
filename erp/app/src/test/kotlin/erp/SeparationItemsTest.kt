package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.planning.application.SeparationItems
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.SeparableOrder
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.FinishedStock
import erp.stock.api.planning.PartStock
import erp.stock.domain.PartBalances
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant
import java.util.UUID

/** As peças que a separação tira do estoque: a OS antiga não gravou a peça de cada linha, e ela vem da ficha publicada. */
@Tag("unit")
class SeparationItemsTest {
    private val group = GroupId("grupo")
    private val product = UUID(0, 1)
    private val panel = UUID(0, 2)
    private val roof = UUID(0, 3)
    private val sheets = mock(ProductionCatalog::class.java)
    private val stock = mock(PartStock::class.java)
    private val items = SeparationItems(sheets, stock, mock(FinishedStock::class.java))

    @Test fun anOldOrderReadsTheMissingPartFromThePublishedSheet() {
        publish(PublishedPiece("Painel", 4, emptyList(), panel), PublishedPiece("Telhado", 2, emptyList(), roof))
        assertEquals(mapOf(panel to 4, roof to 2), items.parts(group, order))
    }

    /** Sem a peça na OS e na ficha não há saldo de onde tirar: a separação para, em vez de seguir sem a peça. */
    @Test fun aPieceWithoutPartInTheSheetStopsTheSeparation() {
        publish(PublishedPiece("Painel", 4, emptyList(), panel), PublishedPiece("Telhado", 2, emptyList()))
        assertThrows<IllegalStateException> { items.parts(group, order) }
    }

    /**
     * Decisão de 30/12/2026: a OS A cortou 8 Painéis e está aberta. A separação da OS B não vê nenhum, nem livre nem guardado; a
     * da A vê os 8. Encerrada a A, a sobra fica livre.
     */
    @Test fun aSeparationNeverTakesPartsCutForAnOpenOrder() {
        val plant = PlantId("fabrica")
        val need = mapOf(panel to 4)
        val held = PartBalances.of(completed = 8, manual = null, used = null, separating = null, held = 8)
        `when`(stock.balances(group, plant, setOf(panel))).thenReturn(mapOf(panel to held))
        val (cutting, other) = UUID(0, 8) to order.id
        val open = mapOf(cutting to SeparableOrder(mapOf(panel to 8L), 2), other to SeparableOrder(emptyMap(), 10))
        val kept = items.held(group, plant, open)
        assertEquals(mapOf(cutting to mapOf(panel to 8L), other to emptyMap<UUID, Long>()), kept)
        items.requireParts(group, plant, order, need, 2, kept.getValue(cutting))
        val refusal = assertThrows<DomainError.Conflict> { items.requireParts(group, plant, order, need, 1, kept.getValue(other)) }
        assertEquals("Saldo livre insuficiente para Painel", refusal.message)
        `when`(stock.balances(group, plant, setOf(panel))).thenReturn(mapOf(panel to PartBalances.of(8, null, null, null)))
        items.requireParts(group, plant, order, need, 2, kept.getValue(other))
    }

    /** Das 8 que a OS guarda, 6 já tinham ido para outra separação antes da regra: a dela conta com as 2 que restam. */
    @Test fun partsSeparatedBeforeTheRuleStayWithTheirSeparation() {
        val plant = PlantId("fabrica")
        val taken = PartBalances.of(completed = 8, manual = null, used = null, separating = 6, held = 8)
        `when`(stock.balances(group, plant, setOf(panel))).thenReturn(mapOf(panel to taken))
        val open = mapOf(order.id to SeparableOrder(mapOf(panel to 8L), 2))
        assertEquals(mapOf(order.id to mapOf(panel to 2L)), items.held(group, plant, open))
    }

    private fun publish(vararg pieces: PublishedPiece) {
        `when`(sheets.sheet(group, product, 1)).thenReturn(
            ProductionSheet(PublishedProduct(product, "CH", "Chalé", 1), pieces.toList(), emptyList(), emptyMap()),
        )
    }

    private val order = OrderView(
        id = UUID(0, 9), number = 1, productId = product, productCode = "CH", productName = "Chalé", version = 1, quantity = 10,
        createdAt = Instant.EPOCH, releasedAt = Instant.EPOCH,
        pieces = listOf(OrderPiece("Painel", 4, emptyList(), panel), OrderPiece("Telhado", 2, emptyList())),
        materials = emptyList(), status = OrderStatus.RELEASED,
    )
}
