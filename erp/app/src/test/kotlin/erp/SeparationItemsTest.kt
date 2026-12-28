package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.planning.application.SeparationItems
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.GroupId
import erp.stock.api.FinishedStock
import erp.stock.api.PartStock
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
    private val items = SeparationItems(sheets, mock(PartStock::class.java), mock(FinishedStock::class.java))

    @Test fun anOldOrderReadsTheMissingPartFromThePublishedSheet() {
        publish(PublishedPiece("Painel", 4, emptyList(), panel), PublishedPiece("Telhado", 2, emptyList(), roof))
        assertEquals(mapOf(panel to 4, roof to 2), items.parts(group, order))
    }

    /** Sem a peça na OS e na ficha não há saldo de onde tirar: a separação para, em vez de seguir sem a peça. */
    @Test fun aPieceWithoutPartInTheSheetStopsTheSeparation() {
        publish(PublishedPiece("Painel", 4, emptyList(), panel), PublishedPiece("Telhado", 2, emptyList()))
        assertThrows<IllegalStateException> { items.parts(group, order) }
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
