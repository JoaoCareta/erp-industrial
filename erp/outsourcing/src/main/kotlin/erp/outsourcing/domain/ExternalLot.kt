package erp.outsourcing.domain

import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.PartnerStep
import erp.shared.kernel.Caps
import erp.shared.kernel.Keyed
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.moneyText
import java.time.LocalDate
import java.util.UUID

/**
 * Unidade em que o serviço foi contratado. Kits voltam como kits prontos; peças voltam à etapa da OS que o terceiro fez, como
 * concluídas nela (o lote antigo que fixou um material volta a ele).
 */
enum class ContractUnit(override val key: String, private val one: String, private val many: String) : Keyed {
    PIECE("piece", "peça", "peças"),
    KIT("kit", "produto", "produtos"),
    ;

    override fun toString() = key

    /** A quantidade com a unidade na concordância: "1 peça", "0 peças", "2 produtos". */
    fun count(quantity: Long) = "$quantity ${if (quantity == 1L) one else many}"

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<ContractUnit>(text)) { "Unidade de contrato inválida" }
    }
}

/** A situação de um lote: nada voltou, voltou parte ou nada mais é esperado ([ExternalLot.state]). */
enum class LotState(override val key: String) : Keyed {
    OPEN("open"),
    PARTIAL("partial"),
    CLOSED("closed"),
    ;

    override fun toString() = key

    companion object {
        fun parse(text: String) = ensureNotNull(keyed<LotState>(text)) { "Situação do lote inválida" }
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

/**
 * A peça da OS e a etapa dela que o terceiro faz, como chegam na remessa por peça. No kit, só a etapa do
 * roteiro do produto, ou nenhuma quando o terceiro faz todas.
 */
data class PieceService(val pieceIndex: Int?, val stepIndex: Int?)

/** O kit inteiro na coluna `piece_index` do lote: o terceiro faz todas as etapas do produto. */
private const val WHOLE_KIT = -1

/**
 * O que o terceiro faz num lote, das colunas `contract_unit`, `piece_index` e `step_index` dele, que só Terceiros lê; o lote antigo
 * por peça não tem etapa. No kit por etapa, `piece_index` é o índice depois das peças da OS ([Dispatch.placed]).
 */
fun stepTarget(unit: ContractUnit, pieceIndex: Int, stepIndex: Int?): StepTarget? = when (unit) {
    ContractUnit.KIT -> stepIndex?.let { StepTarget.Product(it) } ?: StepTarget.WholeKit
    ContractUnit.PIECE -> stepIndex?.let { StepTarget.Piece(pieceIndex, it) }
}

/** A etapa [target], quando existe no roteiro congelado na OS; no kit inteiro e no lote antigo por peça, nenhuma. */
private fun OrderView.stepAt(target: StepTarget?): RouteStep? = when (target) {
    is StepTarget.Piece -> pieces.getOrNull(target.index)?.steps?.getOrNull(target.step)
    is StepTarget.Product -> productSteps.getOrNull(target.step)
    StepTarget.WholeKit, null -> null
}

/**
 * Nome do lote: a peça, ou o produto da OS em kits, e a etapa feita pelo terceiro ("Porta · Pintura"); sem etapa (o lote antigo
 * por peça e o kit em que o terceiro faz todas), só a peça ou o produto.
 */
fun lotName(order: OrderView, unit: ContractUnit, pieceIndex: Int, stepIndex: Int?): String {
    val name = if (unit == ContractUnit.KIT) order.productName else order.pieces[pieceIndex].name
    return order.stepAt(stepTarget(unit, pieceIndex, stepIndex))?.let { "$name · ${it.name}" } ?: name
}

/** Kits que a OS ainda pode mandar a terceiros: os ainda a receber ([toReceive]) menos os que já estão com eles. */
fun kitsRoom(toReceive: Long, withPartners: Long): Long = toReceive - withPartners

/**
 * O limite da etapa [step] da OS na recusa que começa por [over] ("Quantidade acima", "O complemento passa"): sem nenhuma peça
 * (ou produto, pela [unit]) esperando nela ([waiting]), a recusa diz isso em vez de "até 0 peças".
 */
private fun stepLimit(over: String, unit: ContractUnit, step: String, waiting: Long) = when {
    waiting > 0 -> "$over do que espera na etapa $step desta OS: até ${unit.count(waiting)}"
    unit == ContractUnit.KIT -> "Nenhum produto espera na etapa $step desta OS"
    else -> "Nenhuma peça espera na etapa $step desta OS"
}

/** O limite dos produtos que a OS ainda manda ([limit]) na recusa; sem nenhum, ela diz isso em vez de "até 0 produtos". */
private fun orderLimit(limit: Long) = when {
    limit > 0 -> "Quantidade acima do que a OS ainda pode mandar a terceiros: até ${ContractUnit.KIT.count(limit)}"
    else -> "Esta OS não tem mais produtos para mandar a terceiros"
}

/**
 * Pedido de envio a um terceiro. [stepIndex] é a etapa feita por ele; em kits, sem ela, ele faz todas ([WHOLE_KIT]), e com
 * ela a remessa passa ao roteiro do produto ([placed]).
 */
data class Dispatch(
    val orderId: UUID,
    val pieceIndex: Int,
    val partner: String,
    val date: LocalDate,
    val quantity: Int,
    val unitPrice: Money,
    val unit: ContractUnit,
    val stepIndex: Int? = null,
) {
    companion object {
        fun of(
            orderId: UUID,
            unit: ContractUnit,
            service: PieceService,
            partner: String,
            date: LocalDate,
            quantity: Int,
            unitPrice: String,
        ): Dispatch {
            val name = Text.clean(partner)
            val refusal = { "Confira o terceiro e o preço unitário (até ${Caps.text(Caps.UNIT_PRICE)})" }
            ensure(name.length in 1..Limits.NAME, refusal)
            val price = moneyText(unitPrice, Caps.UNIT_PRICE, refusal)
            if (unit == ContractUnit.KIT) return Dispatch(orderId, WHOLE_KIT, name, date, quantity, price, unit, service.stepIndex)
            val index = ensureNotNull(service.pieceIndex?.takeIf { it >= 0 }) { "Selecione a peça" }
            val step = ensureNotNull(service.stepIndex?.takeIf { it >= 0 }) { "Selecione a etapa feita pelo terceiro" }
            return Dispatch(orderId, index, name, date, quantity, price, unit, step)
        }
    }

    /** O que o terceiro faz na remessa; toda remessa nova por peça tem a etapa. */
    fun target(): StepTarget = checkNotNull(stepTarget(unit, pieceIndex, stepIndex)) { "Remessa por peça sem etapa" }

    /** A remessa na [order]: a do kit por etapa vai no índice do roteiro do produto, o que vem depois das peças. */
    fun placed(order: OrderView): Dispatch =
        if (unit == ContractUnit.KIT && stepIndex != null) copy(pieceIndex = order.pieces.size) else this

    /** A peça da OS que vai ao terceiro; em kits, nenhuma. */
    fun piece(order: OrderView): OrderPiece? =
        if (unit == ContractUnit.KIT) null else ensureNotNull(order.pieces.getOrNull(pieceIndex)) { "Peça ausente da OS" }

    /**
     * A etapa que o terceiro faz; em kits, nenhuma quando ele faz todas nem na OS de intermediário, que não os produz
     * ([requireFits]). A etapa fora do roteiro é recusada.
     */
    fun step(order: OrderView): String? {
        val piece = piece(order)
        if (piece == null && (stepIndex == null || order.output != null)) return null
        return ensureNotNull(order.stepAt(stepTarget(unit, pieceIndex, stepIndex))) {
            "Etapa ausente no roteiro ${if (piece == null) "do produto" else "da peça"}"
        }.name
    }

    /** Nome gravado no lote ([lotName]). */
    fun name(order: OrderView): String = lotName(order, unit, pieceIndex, stepIndex)

    /**
     * Recusa o envio de OS não liberada, de kits de uma OS de intermediário (ela não produz kits) e acima de [capacity]: em
     * kits, os a receber menos os que estão com terceiros; por etapa, as peças ou os kits que esperam na etapa feita pelo
     * terceiro, já sem os que estão com eles nela. Cada recusa diz o motivo e o limite; a capacidade só é lida depois das outras recusas.
     */
    fun requireFits(order: OrderView, capacity: () -> Long) {
        ensureNoConflict(order.status == OrderStatus.RELEASED) { "A OS não está liberada: só OS liberada envia a terceiros" }
        ensureNoConflict(unit != ContractUnit.KIT || order.output == null) {
            "A OS de produto intermediário não monta produto: envie as peças dela por peça"
        }
        val limit = capacity()
        ensureNoConflict(quantity <= limit) {
            step(order)?.let { stepLimit("Quantidade acima", unit, it, limit) } ?: orderLimit(limit)
        }
    }
}

/** Material e unidade que recebiam as peças devolvidas, fixados no envio dos lotes antigos. */
data class ReturnTarget(val material: UUID, val unit: UUID) {
    companion object {
        /**
         * Só vai a terceiros a peça da OS ligada a uma peça cadastrada ([part]); não precisa de material com o nome dela. As
         * devolvidas voltam à etapa da OS.
         */
        fun requireRegistered(piece: String, part: UUID?) {
            if (part == null) conflict("A peça $piece desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros")
        }
    }
}

/** O encerramento com a perda de um lote: o comando [id], o dia do clique e a última devolução que trouxe peças, que o libera. */
data class Closure(val id: UUID, val on: LocalDate, val lastReturn: UUID)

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
    /** A etapa feita pelo terceiro; nula em kits de que ele faz todas e nos lotes antigos por peça, fora do roteiro. */
    val stepIndex: Int? = null,
    /** A última devolução, que liberou o lote (ADR 0011); no encerramento com a perda, a última que trouxe peças. */
    val releaseEvent: UUID? = null,
    /** O comando que encerrou o lote com a perda, gravado em `external_closure` com o autor. */
    val closure: UUID? = null,
) {
    val delivered get() = deliveries.sumOf { it.returned }
    val withPartner get() = quantity.toLong() - delivered - deliveries.sumOf { it.lost.toLong() } +
        supplements.sumOf { it.quantity.toLong() }
    val pending get() = when {
        releaseOnCompletion -> if (releasedOn == null) quantity.toLong() - delivered else 0L
        else -> withPartner
    }
    val state get() = when {
        pending == 0L -> LotState.CLOSED
        delivered > 0 -> LotState.PARTIAL
        else -> LotState.OPEN
    }
    val serviceOnReturned: Money get() = unitPrice * delivered

    /** O que o terceiro faz no lote; nulo no lote antigo por peça, fora do roteiro. */
    private val step get() = stepTarget(unit, pieceIndex, stepIndex)

    /**
     * Material que recebe as peças desta devolução: só no lote antigo de peças, com peças devolvidas e o destino fixado no envio.
     * No lote por etapa, as devolvidas contam como concluídas na etapa da OS (a Produção as lê) e não entram em estoque nenhum;
     * o lote antigo sem material só fecha o saldo dele.
     */
    fun stocking(delivery: Delivery): ReturnTarget? = target.takeIf { unit == ContractUnit.PIECE && delivery.returned > 0 }

    /** Kits prontos que esta devolução entrega à OS: só em kits de que o terceiro fez todas as etapas, com kits devolvidos. */
    fun kitsIn(delivery: Delivery): Int? = delivery.returned.takeIf { unit == ContractUnit.KIT && stepIndex == null && it > 0 }

    /** As peças que esta devolução traz à etapa da OS que o terceiro fez; em kits, no lote antigo e só com perda, nenhuma. */
    fun piecesIn(delivery: Delivery): PartnerStep? = step.takeIf { unit == ContractUnit.PIECE && delivery.returned > 0 }
        ?.let { PartnerStep(it, sent = 0, returned = delivery.returned.toLong(), lost = 0, service = Money.ZERO) }

    /** Kits da OS que se perderam no terceiro nesta devolução; na remessa por peça, nenhum. */
    fun kitsLostIn(delivery: Delivery): Int = if (unit == ContractUnit.KIT) delivery.lost else 0

    /** Uma repetição do envio só é aceita com os mesmos dados. */
    fun requireSameAs(dispatch: Dispatch) = ensureNoConflict(
        orderId == dispatch.orderId && pieceIndex == dispatch.pieceIndex && quantity == dispatch.quantity && date == dispatch.date &&
            partner == dispatch.partner && unitPrice == dispatch.unitPrice && unit == dispatch.unit && stepIndex == dispatch.stepIndex,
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

    /**
     * Encerra com a perda: o terceiro devolveu o que pôde, nada está com ele e a reposição não vem, então o
     * lote é liberado em [on] pelas peças devolvidas e o pendente zera. A recusa diz o que falta.
     */
    fun closeWithLoss(on: LocalDate, event: UUID): Closure {
        ensureNoConflict(releaseOnCompletion) { "Este lote já paga só as peças devolvidas" }
        ensureNoConflict(releasedOn == null && delivered < quantity) { "Lote encerrado" }
        ensureNoConflict(withPartner == 0L) { "Ainda há peças com o terceiro: registre o retorno ou a perda antes de encerrar" }
        ensureNoConflict(delivered > 0) { "Nenhuma peça voltou: não há serviço a pagar" }
        return Closure(event, on, deliveries.last { it.returned > 0 }.id)
    }

    /** O encerramento com a perda já foi registrado por este comando: a repetição devolve o gravado. */
    fun hasClosed(event: UUID) = closure == event

    fun hasRecorded(supplement: Supplement): Boolean {
        val existing = supplements.find { it.id == supplement.id } ?: return false
        if (existing != supplement) lotConflict()
        return true
    }

    /**
     * Complementos repõem perdas, e só existem nos contratos que se encerram pela conclusão. No lote por etapa, o complemento
     * sai da fila da etapa da OS [order]: no máximo as peças que esperam nela ([waiting], lido por último).
     */
    fun requireAccepts(supplement: Supplement, order: OrderView, waiting: (StepTarget) -> Long) {
        ensureNoConflict(releaseOnCompletion) { "Este lote não repõe perdas: o contrato paga só as peças devolvidas" }
        ensureNoConflict(releasedOn == null) { "Lote encerrado" }
        ensureNoConflict(supplement.date >= date) { "A data do complemento não pode ser anterior à data do envio" }
        val room = room(supplement.date, physical = false)
        ensureNoConflict(supplement.quantity <= room) { "O complemento passa das perdas a repor na data dele: até ${unit.count(room)}" }
        val target = step?.takeUnless { it == StepTarget.WholeKit } ?: return
        val queue = waiting(target)
        ensureNoConflict(supplement.quantity <= queue) {
            stepLimit("O complemento passa", unit, checkNotNull(order.stepAt(target)).name, queue)
        }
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
