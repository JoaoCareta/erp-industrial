package erp.sales.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import java.time.LocalDate
import java.util.UUID

@Suppress("EnumEntryName")
enum class SaleStatus { confirmed, shipped, cancelled, legacy }

private const val SALE_CONFLICT = "Confira a data, a quantidade e a situação da venda"
private val PRICE = Regex("""\d{1,13}(\.\d{1,2})?""")

/**
 * Venda de kits acabados. A confirmação reserva o saldo de acabados até a expedição ou o cancelamento.
 * Ajustes comerciais e inspeções de devolução são livros separados, limitados ao expedido em cada remessa.
 */
data class Sale(
    val id: UUID,
    val productId: UUID,
    val date: LocalDate,
    val channel: String,
    val quantity: Int,
    val unitPrice: String,
    val status: SaleStatus = SaleStatus.confirmed,
    val shipped: Int = 0,
    val adjusted: Int = 0,
    val inspected: Int = 0,
) {
    val total get() = (unitPrice.toBigDecimal() * quantity.toBigDecimal()).toPlainString()

    /** A chave da venda só pode ser repetida com os mesmos dados da confirmação. */
    fun requireSameAs(request: Sale) =
        ensureNoConflict(copy(status = SaleStatus.confirmed, shipped = 0, adjusted = 0, inspected = 0) == request) {
            "Chave já utilizada em outra venda"
        }

    fun requireDispatchable(on: LocalDate, kits: Int) =
        ensureNoConflict(status == SaleStatus.confirmed && on >= date && kits <= quantity - shipped) { SALE_CONFLICT }

    /** Devolve falso quando a venda já foi cancelada na mesma data. */
    fun cancels(on: LocalDate, cancelledOn: LocalDate?): Boolean {
        if (status == SaleStatus.cancelled) {
            ensureNoConflict(cancelledOn == on) { SALE_CONFLICT }
            return false
        }
        ensureNoConflict(on >= date && shipped == 0) { SALE_CONFLICT }
        return true
    }

    companion object {
        fun confirm(id: UUID, productId: UUID, date: LocalDate, channel: String, quantity: Int, unitPrice: String): Sale {
            val name = channel.trim()
            ensure(name.length in 1..120 && PRICE.matches(unitPrice)) { "Confira o canal e o preço" }
            return Sale(id, productId, date, name, quantity, unitPrice.toBigDecimal().setScale(2).toPlainString())
        }
    }
}

data class SaleDispatch(val id: UUID, val date: LocalDate, val quantity: Int, val adjusted: Int, val inspected: Int)

@Suppress("EnumEntryName")
enum class ReturnKind { adjustment, inspection }

/** Ajuste comercial ou inspeção física sobre uma remessa; somente a inspeção devolve kits bons ao estoque. */
data class ReturnRecord(val kind: ReturnKind, val date: LocalDate, val quantity: Int, val damaged: Int, val reason: String) {
    init {
        ensure(reason.length in 1..500) { "Informe o motivo" }
    }

    val good get() = quantity - damaged

    /** Devolve falso numa repetição idêntica do mesmo evento. */
    fun accepts(shipment: SaleDispatch, previous: ReturnRecord?): Boolean {
        if (previous != null) {
            ensureNoConflict(previous == this) { SALE_CONFLICT }
            return false
        }
        val already = if (kind == ReturnKind.inspection) shipment.inspected else shipment.adjusted
        ensureNoConflict(date >= shipment.date && quantity <= shipment.quantity - already) { SALE_CONFLICT }
        return true
    }
}

fun requireSameDispatch(existing: SaleDispatch, on: LocalDate, kits: Int) =
    ensureNoConflict(existing.date == on && existing.quantity == kits) { SALE_CONFLICT }
