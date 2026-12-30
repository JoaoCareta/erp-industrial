package erp.stock.domain

import erp.shared.kernel.Keyed
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.stock.api.PriceInUse
import erp.stock.api.PurchaseOrigin
import erp.stock.api.PurchaseOrigins
import java.time.Instant
import java.util.UUID

enum class MovementKind(override val key: String) : Keyed {
    OPENING("opening"),
    RECEIPT("receipt"),
    REVERSAL("reversal"),
    CONSUMPTION("consumption"),
    INTERNAL("internal"),

    /** Devolução de uma baixa de apontamento: entra a quantidade baixada, com a origem, a OS e o apontamento da baixa. */
    RETURN("return"),

    /** O ajuste do administrador (ADR 0055): a diferença até o contado, com o sinal dela. Corrige-se com outro ajuste. */
    ADJUSTMENT("adjustment"),
    ;

    override fun toString() = key
}

data class Movement(
    val requestId: UUID,
    val quantity: Quantity,
    val occurredAt: Instant,
    val kind: MovementKind,
    val sourceId: UUID?,
    val orderId: UUID?,
    val reportId: UUID?,
    val receiptId: UUID? = null,
    val actorName: String? = null,
    /** Já estornado: some a ação de estorno mesmo quando o estorno está em outra página. */
    val reversed: Boolean = false,
    /** Tipo e instante do movimento de origem de um estorno, para o rótulo da origem em qualquer página. */
    val sourceKind: MovementKind? = null,
    val sourceAt: Instant? = null,
    /** O número da OS de [orderId] (`OrderNumbers`), para a tela dizer `OS-0001` e nunca o identificador. */
    val orderNumber: Long? = null,
    /** A compra que gerou a entrada ([PurchaseOrigins]); nula na entrada manual e nos outros movimentos. */
    val purchase: PurchaseOrigin? = null,
    /** No estorno, a compra da entrada que ele desfaz, para a origem dizer a compra em qualquer página. */
    val sourcePurchase: PurchaseOrigin? = null,
)

/** A reserva que a OS [orderId] devolveu ao livre, com o [number] da OS para a tela (`OrderNumbers`). */
data class ReservationRelease(val orderId: UUID, val quantity: Quantity, val number: Long? = null)

/** Extrato de um material na fábrica: físico, reservado para OS e disponível. */
data class Balance(
    val physical: Quantity,
    val reserved: Quantity,
    val available: Quantity,
    val unitCode: String,
    /** Uma página do extrato, do mais recente para o mais antigo; [next] pede a anterior. */
    val movements: List<Movement>,
    /** Uma página das reservas liberadas, em ordem fixa; [releasesNext] pede a seguinte. */
    val releases: List<ReservationRelease>,
    /** Já houve lançamento do material na fábrica, em qualquer página: o inventário inicial só entra antes do primeiro. */
    val opened: Boolean = movements.isNotEmpty(),
    val next: String? = null,
    val releasesNext: String? = null,
    /** Preço em uso da matéria-prima em Compras, só para leitura e só para quem vê `stock.data.costs` ([showsCosts]). */
    val priceInUse: PriceInUse? = null,
    /** O físico ao preço em uso ([priceInUse]), em reais; nulo sem preço, no custo calculado ou sem `stock.data.costs`. */
    val stockValue: Money? = null,
    val showsCosts: Boolean = false,
)
