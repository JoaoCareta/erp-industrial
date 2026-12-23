package erp.sales.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.moneyText
import erp.shared.kernel.notFound
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class SaleStatus(override val key: String) : Keyed {
    CONFIRMED("confirmed"),
    SHIPPED("shipped"),
    CANCELLED("cancelled"),
    LEGACY("legacy"),
    ;

    override fun toString() = key
}

/** `1 estornada`, `2 estornadas`: a quantidade nas recusas de Vendas, no singular com 1. */
internal fun counted(count: Number, one: String, many: String) = "$count " + if (count.toLong() == 1L) one else many

/** `1 unidade`, `6 unidades`. */
internal fun kits(count: Number) = counted(count, "unidade", "unidades")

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
    val unitPrice: Money?,
    val status: SaleStatus = SaleStatus.CONFIRMED,
    val shipped: Int = 0,
    val adjusted: Int = 0,
    val inspected: Int = 0,
    val channelId: String? = null,
    val referencePrice: Money? = null,
    /** Quem registrou, só nas consultas e para quem vê os nomes. */
    val actorName: String? = null,
) {
    val total get() = unitPrice?.times(quantity)

    /** Sem o campo de preços, a venda segue sem preço unitário, preço de referência e total. */
    fun withoutPrices() = copy(unitPrice = null, referencePrice = null)

    /** A chave da venda só pode ser repetida com os mesmos dados da confirmação. */
    fun requireSameAs(request: Sale) =
        ensureNoConflict(copy(status = SaleStatus.CONFIRMED, shipped = 0, adjusted = 0, inspected = 0) == request) {
            "Chave já utilizada em outra venda"
        }

    /** Cada recusa diz o motivo e o número que falta (Dia na fábrica, A1-37). */
    fun requireDispatchable(on: LocalDate, count: Int) {
        ensureNoConflict(status == SaleStatus.CONFIRMED) { "Só a venda confirmada pode ser expedida" }
        ensureNoConflict(on >= date) { "A data da expedição não pode ser anterior à data da venda" }
        ensureNoConflict(count <= quantity - shipped) {
            "A expedição cabe até ${kits(quantity - shipped)}: ${counted(quantity, "vendida", "vendidas")}, " +
                counted(shipped, "já expedida", "já expedidas")
        }
    }

    /** Devolve falso quando a venda já foi cancelada na mesma data. */
    fun cancels(on: LocalDate, cancelledOn: LocalDate?): Boolean {
        if (status == SaleStatus.CANCELLED) {
            ensureNoConflict(cancelledOn == on) { "A venda já foi cancelada em outra data" }
            return false
        }
        ensureNoConflict(on >= date) { "A data do cancelamento não pode ser anterior à data da venda" }
        ensureNoConflict(shipped == 0) { "A venda já tem expedição: reconheça um estorno em vez de cancelar" }
        return true
    }

    /** Uma confirmação já gravada conserva o nome original do canal e continua repetível depois que o canal é desabilitado. */
    fun ofChannel(previous: Sale?, currentName: (channelId: String) -> String, reference: (channelId: String) -> Money?): Sale {
        val id = checkNotNull(channelId) { "A confirmação sempre traz o canal" }
        return copy(
            channel = previous?.channel ?: currentName(id),
            referencePrice = if (previous != null) previous.referencePrice else reference(id),
        )
    }

    companion object {
        /** A situação da venda gravada: a antiga fica antiga, a cancelada fica cancelada e a expedida por inteiro, expedida. */
        fun status(legacy: Boolean, cancelled: Boolean, shipped: Int, quantity: Int): SaleStatus = when {
            legacy -> SaleStatus.LEGACY
            cancelled -> SaleStatus.CANCELLED
            shipped == quantity -> SaleStatus.SHIPPED
            else -> SaleStatus.CONFIRMED
        }

        /**
         * Pedido de venda de um canal cadastrado em Custos ([channelId], obrigatório): a venda guarda o nome vigente dele
         * (veja [ofChannel]). Vendas antigas, de antes do cadastro de canais, ficam sem [channelId].
         */
        fun confirm(
            id: UUID,
            productId: UUID,
            date: LocalDate,
            channel: String,
            quantity: Int,
            unitPrice: String,
            channelId: String?,
        ): Sale {
            val name = Text.clean(channel)
            ensure(name.length in 1..Limits.SALE_CHANNEL) { "Confira o canal" }
            ensure(!channelId.isNullOrBlank()) { "Escolha um canal de venda cadastrado" }
            return Sale(
                id,
                productId,
                date,
                name,
                quantity,
                normalizedPrice(unitPrice),
                channelId = channelId,
            )
        }

        private fun normalizedPrice(value: String): Money =
            moneyText(value, Caps.UNIT_PRICE) { "Informe um preço com até duas casas decimais, até ${Caps.text(Caps.UNIT_PRICE)}" }
    }
}

/**
 * [recordedAt]: quando a remessa foi registrada, para separar duas do mesmo dia; nulo nas gravadas antes de existir.
 * [inspected] não conta as inspeções estornadas, que seguem em [inspections] com a data do estorno.
 */
data class SaleDispatch(
    val id: UUID,
    val date: LocalDate,
    val quantity: Int,
    val adjusted: Int,
    val inspected: Int,
    val recordedAt: Instant? = null,
    val inspections: List<Inspection> = emptyList(),
)

enum class ReturnKind(override val key: String) : Keyed {
    ADJUSTMENT("adjustment"),
    INSPECTION("inspection"),
    ;

    override fun toString() = key
}

/** Ajuste comercial ou inspeção física sobre uma remessa; somente a inspeção devolve kits bons ao estoque. */
data class ReturnRecord(val kind: ReturnKind, val date: LocalDate, val quantity: Int, val damaged: Int, val reason: String) {
    init {
        ensure(reason.length in 1..Limits.NOTE) { "Informe o motivo" }
    }

    val good get() = quantity - damaged

    /** Devolve falso numa repetição idêntica do mesmo evento. */
    fun accepts(shipment: SaleDispatch, previous: ReturnRecord?): Boolean {
        if (previous != null) {
            ensureNoConflict(previous == this) { "Chave já utilizada em outro lançamento" }
            return false
        }
        ensureNoConflict(date >= shipment.date) { "A data não pode ser anterior à data da expedição" }
        if (kind == ReturnKind.INSPECTION) requireInspectable(shipment) else requireAdjustable(shipment)
        return true
    }

    /** Dia na fábrica, A1-36: a inspeção física cabe só nos kits estornados da remessa que ainda não foram inspecionados. */
    private fun requireInspectable(shipment: SaleDispatch) {
        ensureNoConflict(shipment.adjusted > 0) {
            "Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física"
        }
        // As inspeções gravadas antes desta regra podem passar dos estornados: o que cabe nunca fica negativo.
        val room = (shipment.adjusted - shipment.inspected).coerceAtLeast(0)
        ensureNoConflict(quantity <= room) {
            "A inspeção cabe até ${kits(room)}: " +
                "${counted(shipment.adjusted, "estornada", "estornadas")} nesta expedição, " +
                counted(shipment.inspected, "já inspecionada", "já inspecionadas")
        }
    }

    private fun requireAdjustable(shipment: SaleDispatch) = ensureNoConflict(quantity <= shipment.quantity - shipment.adjusted) {
        "O estorno cabe até ${kits(shipment.quantity - shipment.adjusted)}: ${counted(shipment.quantity, "expedida", "expedidas")}, " +
            counted(shipment.adjusted, "já estornada", "já estornadas")
    }

    companion object {
        fun adjustment(date: LocalDate, quantity: Int, reason: String) =
            ReturnRecord(ReturnKind.ADJUSTMENT, date, quantity, 0, Text.clean(reason))

        /** A inspeção separa os kits bons, que voltam ao estoque, dos avariados; juntos somam a devolução. */
        fun inspection(date: LocalDate, good: Int, damaged: Int, reason: String): ReturnRecord {
            val quantity = good.toLong() + damaged
            ensure(quantity in 1..Int.MAX_VALUE.toLong()) { "Informe ao menos 1 unidade aproveitável ou avariada" }
            return ReturnRecord(ReturnKind.INSPECTION, date, quantity.toInt(), damaged, Text.clean(reason))
        }
    }
}

/** A expedição [id] desta venda, entre as dela; outra chave é ausente. */
fun List<SaleDispatch>.shipment(id: UUID): SaleDispatch = find { it.id == id } ?: notFound("Expedição ausente nesta venda")

fun requireSameDispatch(existing: SaleDispatch, on: LocalDate, count: Int) =
    ensureNoConflict(existing.date == on && existing.quantity == count) { "Chave já utilizada em outra expedição" }
