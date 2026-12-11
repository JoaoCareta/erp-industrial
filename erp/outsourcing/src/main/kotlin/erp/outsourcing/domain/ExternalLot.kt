package erp.outsourcing.domain

import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.Caps
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Text
import erp.shared.kernel.UnitCost
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.moneyText
import erp.stock.api.StockedParts
import java.time.LocalDate
import java.util.UUID

/**
 * Unidade em que o serviço foi contratado. Kits voltam como kits prontos; peças voltam prontas ao estoque de peças (o lote
 * antigo que fixou um material volta a ele).
 */
enum class ContractUnit(override val key: String, private val one: String, private val many: String) : Keyed {
    PIECE("piece", "peça", "peças"),
    KIT("kit", "kit", "kits"),
    ;

    override fun toString() = key

    /** A quantidade com a unidade na concordância: "1 peça", "0 peças", "2 kits". */
    fun count(quantity: Long) = "$quantity ${if (quantity == 1L) one else many}"

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<ContractUnit>(text)) { "Unidade de contrato inválida" }
    }
}

data class Delivery(val id: UUID, val date: LocalDate, val returned: Int, val lost: Int, val note: String, val kitReceiptId: UUID? = null) {
    init {
        ensure(note.length in 1..Limits.NOTE && returned >= 0 && lost >= 0 && returned.toLong() + lost > 0) {
            "Informe a observação e a quantidade devolvida ou perdida"
        }
    }
}

data class Supplement(val id: UUID, val date: LocalDate, val quantity: Int, val note: String) {
    init {
        ensure(note.length in 1..Limits.NOTE && quantity >= 1) { "Informe a observação e a quantidade complementada" }
    }
}

/** Pedido de envio a um terceiro. Em kits, `pieceIndex` é -1. */
data class Dispatch(
    val orderId: UUID,
    val pieceIndex: Int,
    val partner: String,
    val date: LocalDate,
    val quantity: Int,
    val unitPrice: Money,
    val unit: ContractUnit,
) {
    companion object {
        fun of(
            orderId: UUID,
            unit: ContractUnit,
            pieceIndex: Int?,
            partner: String,
            date: LocalDate,
            quantity: Int,
            unitPrice: String,
        ): Dispatch {
            val name = Text.clean(partner)
            val refusal = { "Confira o terceiro e o preço unitário (até ${Caps.text(Caps.UNIT_PRICE)})" }
            ensure(name.length in 1..Limits.NAME, refusal)
            val price = moneyText(unitPrice, Caps.UNIT_PRICE, refusal)
            val index = when (unit) {
                ContractUnit.KIT -> -1
                ContractUnit.PIECE -> ensureNotNull(pieceIndex?.takeIf { it >= 0 }) { "Selecione a peça" }
            }
            return Dispatch(orderId, index, name, date, quantity, price, unit)
        }
    }

    /** A peça da OS que vai ao terceiro; em kits, nenhuma. */
    fun piece(order: OrderView): OrderPiece? =
        if (unit == ContractUnit.KIT) null else ensureNotNull(order.pieces.getOrNull(pieceIndex)) { "Peça ausente da OS" }

    /** Nome gravado no lote: o da peça enviada ou, em kits, o do produto da OS. */
    fun name(order: OrderView): String = piece(order)?.name ?: order.productName

    /**
     * Recusa o envio acima do que a OS ainda pode mandar: os kits ainda a receber ([toReceive], lido só em kits) ou as peças
     * de todos os kits, descontado o que já está com terceiros ([withPartners]).
     */
    fun requireFits(order: OrderView, toReceive: () -> Long, withPartners: () -> Long) {
        val limit = piece(order)?.let { order.quantity.toLong() * it.perKit } ?: toReceive()
        requireFits(order.status == OrderStatus.RELEASED, order.output != null, limit - withPartners())
    }

    /**
     * Recusa o envio de OS não liberada, de kits de uma OS de intermediário (ela não produz kits) e acima de [capacity],
     * o que a OS ainda pode mandar a terceiros descontado o que já está com eles; cada recusa diz o motivo e o limite.
     */
    fun requireFits(released: Boolean, producesIntermediate: Boolean, capacity: Long) {
        ensureNoConflict(released) { "A OS não está liberada: só OS liberada envia a terceiros" }
        ensureNoConflict(unit != ContractUnit.KIT || !producesIntermediate) {
            "A OS de subproduto não produz kits: envie as peças dela por peça"
        }
        ensureNoConflict(quantity <= capacity) {
            "Quantidade acima do que a OS ainda pode mandar a terceiros: até ${unit.count(maxOf(capacity, 0))}"
        }
    }
}

/** Material e unidade que recebiam as peças devolvidas, fixados no envio dos lotes antigos (antes do Dia na fábrica, A1-41). */
data class ReturnTarget(val material: UUID, val unit: UUID) {
    companion object {
        /**
         * Só vai a terceiros a peça da OS ligada a uma peça cadastrada ([part]): é nela que as peças devolvidas entram, prontas,
         * no estoque de peças. Não precisa mais de um material com o nome da peça (Dia na fábrica, A1-41).
         */
        fun requireRegistered(piece: String, part: UUID?) {
            if (part == null) conflict("A peça $piece desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros")
        }
    }
}

private const val LOT_CONFLICT = "Confira a remessa, a data e a quantidade pendente"

fun lotConflict(): Nothing = conflict(LOT_CONFLICT)

/**
 * Lote enviado a um terceiro. O saldo físico acompanha perdas e complementos; nos contratos que se encerram pela
 * conclusão, a obrigação termina quando todas as unidades contratadas voltam.
 */
data class ExternalLot(
    val id: UUID,
    val orderId: UUID,
    val pieceIndex: Int,
    val partner: String,
    val date: LocalDate,
    val quantity: Int,
    val unitPrice: Money,
    val unit: ContractUnit,
    val releasedOn: LocalDate?,
    val deliveries: List<Delivery>,
    val supplements: List<Supplement>,
    val lotNumber: Long,
    val releaseOnCompletion: Boolean,
    /** Material do catálogo que recebe as peças devolvidas, fixado no envio. */
    val target: ReturnTarget? = null,
) {
    val delivered get() = deliveries.sumOf { it.returned }
    val withPartner get() = quantity.toLong() - delivered - deliveries.sumOf { it.lost.toLong() } +
        supplements.sumOf { it.quantity.toLong() }
    val pending get() = if (releaseOnCompletion) quantity.toLong() - delivered else withPartner
    val serviceOnReturned: Money get() = unitPrice * delivered

    /** Material que recebe as peças desta devolução: só no lote antigo de peças, com peças devolvidas e o destino fixado no envio. */
    fun stocking(delivery: Delivery): ReturnTarget? = target.takeIf { unit == ContractUnit.PIECE && delivery.returned > 0 }

    /**
     * As peças desta devolução que entram prontas no estoque de peças, na peça cadastrada da OS ([order]), ao preço do serviço
     * por peça: só em peças, sem material fixado no envio e com peças devolvidas (Dia na fábrica, A1-41).
     */
    fun partsIn(delivery: Delivery, order: OrderView): StockedParts? =
        order.pieces.getOrNull(pieceIndex)?.partId?.takeIf { unit == ContractUnit.PIECE && target == null && delivery.returned > 0 }
            ?.let { StockedParts(delivery.id, orderId, it, null, delivery.returned, UnitCost.of(unitPrice.amount)) }

    /** O motivo do movimento das peças devolvidas no estoque de peças: o lote e o terceiro. */
    fun returnReason() = "Lote $lotNumber · $partner"

    /** Kits prontos que esta devolução entrega à OS: só em kits, com kits devolvidos. */
    fun kitsIn(delivery: Delivery): Int? = delivery.returned.takeIf { unit == ContractUnit.KIT && it > 0 }

    /** Uma repetição do envio só é aceita com os mesmos dados. */
    fun requireSameAs(dispatch: Dispatch) = ensureNoConflict(
        orderId == dispatch.orderId && pieceIndex == dispatch.pieceIndex && quantity == dispatch.quantity && date == dispatch.date &&
            partner == dispatch.partner && unitPrice == dispatch.unitPrice && unit == dispatch.unit,
    ) { LOT_CONFLICT }

    /** Devolve verdadeiro quando a devolução já foi registrada com os mesmos dados. */
    fun hasRecorded(delivery: Delivery): Boolean {
        val existing = deliveries.find { it.id == delivery.id } ?: return false
        if (existing.copy(kitReceiptId = null) != delivery) lotConflict()
        return true
    }

    /** A devolução não vem antes do envio nem passa do que estava com o terceiro na data dela e depois ([room]). */
    fun requireAccepts(delivery: Delivery) {
        ensureNoConflict(delivery.date >= date) { "A data do retorno não pode ser anterior à data do envio" }
        val room = room(delivery.date, physical = true)
        ensureNoConflict(delivery.returned.toLong() + delivery.lost <= room) {
            "Devolvidas e perdas passam do que estava com o terceiro na data do retorno: até ${unit.count(room)}"
        }
    }

    /** Data de liberação quando esta devolução completa um contrato que se encerra pela conclusão. */
    fun completionOn(delivery: Delivery): LocalDate? {
        if (!releaseOnCompletion || delivered + delivery.returned != quantity) return null
        return maxOf(delivery.date, deliveries.filter { it.returned > 0 }.maxOfOrNull { it.date } ?: delivery.date)
    }

    fun hasRecorded(supplement: Supplement): Boolean {
        val existing = supplements.find { it.id == supplement.id } ?: return false
        if (existing != supplement) lotConflict()
        return true
    }

    /** Complementos repõem perdas, e só existem nos contratos que se encerram pela conclusão. */
    fun requireAccepts(supplement: Supplement) {
        ensureNoConflict(releaseOnCompletion) { "Este lote não repõe perdas: o contrato paga só as peças devolvidas" }
        ensureNoConflict(supplement.date >= date) { "A data do complemento não pode ser anterior à data do envio" }
        val room = room(supplement.date, physical = false)
        ensureNoConflict(supplement.quantity <= room) { "O complemento passa das perdas a repor na data dele: até ${unit.count(room)}" }
    }

    /**
     * O que um lançamento retroativo em [on] ainda pode tirar sem deixar negativo, em nenhum dia dali em diante, o físico com
     * o terceiro ([physical]) ou as perdas ainda a repor: o menor saldo da data em diante.
     */
    private fun room(on: LocalDate, physical: Boolean): Long {
        val changes = sortedMapOf(on to 0L)
        fun add(day: LocalDate, delta: Long) {
            changes.merge(day, delta, Long::plus)
        }
        deliveries.forEach { add(it.date, if (physical) -it.returned.toLong() - it.lost else it.lost.toLong()) }
        supplements.forEach { add(it.date, if (physical) it.quantity.toLong() else -it.quantity.toLong()) }
        var balance = if (physical) quantity.toLong() else 0L
        return changes.mapNotNull { (day, change) ->
            balance += change
            balance.takeIf { day >= on }
        }.min()
    }
}
