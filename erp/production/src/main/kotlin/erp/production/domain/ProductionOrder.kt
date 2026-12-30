package erp.production.domain

import com.fasterxml.jackson.annotation.JsonIgnore
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.StageReport
import erp.production.api.routeAt
import erp.shared.kernel.Caps
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.forbidden
import erp.shared.kernel.isMoneyText
import erp.stock.api.StockPart
import erp.stock.api.WaitingReservation
import java.time.Instant
import java.util.UUID

/** Progresso de uma linha do roteiro: OS, peça, etapa, quantidade apontada e perdida ([lost]). */
data class StepTotal(val order: UUID, val piece: Int, val step: Int, val amount: Long, val lost: Long = 0)

/**
 * Uma OS aberta de um produto intermediário, para a faixa de falta avisar dela antes de oferecer outra (dia na fábrica, A2-14), com o que
 * ela ainda entrega ([remaining]): a em rascunho, o lote; a liberada, o que resta a conferir (R2-05).
 */
data class OpenOrder(val id: UUID, val number: Long, val quantity: Int, val status: OrderStatus, val remaining: Int)

/**
 * Os dados do encerramento, os digitados e os gravados: o motivo, a perda de cada material e, no intermediário, o custo total
 * (nulo quando quem encerra não o informa).
 */
data class Closure(val reason: String, val losses: Map<UUID, Quantity>, val totalCost: Money?) {
    /** Os mesmos dados que [recorded]; sem o custo informado, só o motivo e as perdas se comparam. */
    fun repeats(recorded: Closure) =
        reason == recorded.reason && losses == recorded.losses && (totalCost == null || totalCost == recorded.totalCost)
}

/**
 * Ordem de produção. Fixa o roteiro e os materiais da ficha publicada; a liberação reserva os materiais e o encerramento
 * devolve a reserva restante. Uma OS com `output` abastece um intermediário no estoque em vez de kits acabados. O que aconteceu
 * com ela fora da própria linha vem no [OrderInWork].
 */
data class ProductionOrder(
    val id: UUID,
    val number: Long,
    val productId: UUID,
    val productCode: String,
    val productName: String,
    val version: Int,
    val quantity: Int,
    val createdAt: Instant,
    val releasedAt: Instant?,
    val pieces: List<OrderPiece>,
    val materials: List<OrderMaterial>,
    val closedAt: Instant? = null,
    val closureReason: String? = null,
    val output: OrderOutput? = null,
    /**
     * O que faltou na liberação "mesmo assim" (composição, 5.5a), gravado na liberação. A falta que resta é menor quando o
     * material chega e a OS reserva sozinha ([remaining], composição, 5.7).
     */
    val shortages: List<MaterialShortage> = emptyList(),
    val productSteps: List<RouteStep> = emptyList(),
    /** As peças do estoque que a OS recebeu ([StockParts]): cortam menos e entram na etapa seguinte à delas. */
    val stockParts: List<StockPart> = emptyList(),
    /** Kit de produtos (ADR 0028): os produtos por unidade do kit, que a OS recebe só pela separação ([SeparatedKits]). */
    val bundleLines: List<OrderBundleLine> = emptyList(),
    /** As peças que quebraram no estoque enquanto a OS as guardava ([LostParts]): os kits que dependiam delas não fecham. */
    @get:JsonIgnore val lostParts: List<LostPart> = emptyList(),
    /** O grupo da fábrica da OS, onde está a ficha publicada de uma OS antiga. */
    @get:JsonIgnore val groupId: GroupId? = null,
    /** Quando as peças da OS encerrada entraram no total gravado (ADR 0045); nulo na aberta e na encerrada antes dele. */
    @get:JsonIgnore val partsSettledAt: Instant? = null,
) {
    /** OS de kit de produtos: sem peças, as unidades entram no roteiro do kit só pelas separações dos produtos. */
    val bundle get() = bundleLines.isNotEmpty()

    /** Só a OS de unidades com roteiro do produto perde unidades depois dele (A1); sem ele, a unidade se forma na conferência. */
    val finishedLossAllowed get() = !producesIntermediate && productSteps.isNotEmpty()

    val status: OrderStatus
        get() = when {
            closedAt != null -> OrderStatus.CLOSED
            releasedAt == null -> OrderStatus.DRAFT
            else -> OrderStatus.RELEASED
        }

    val producesIntermediate get() = output != null

    /**
     * OS de produto intermediário: produz o próprio produto intermediário, numa peça sem cadastro. O produto com saída também é de intermediário,
     * mas a peça dele é cadastrada e o excedente dela segue a rota do kit.
     */
    val producesIntermediateProduct get() = output?.materialId == productId

    /** Roteiro de um índice de peça dos apontamentos, como em [OrderView.route]. */
    fun route(pieceIndex: Int) = routeAt(pieces, productSteps, pieceIndex)

    /** As peças que fecham kits pelo roteiro, com o índice de cada uma: as que têm etapa e entram no kit. */
    fun routedPieces() = pieces.withIndex().filter { (_, piece) -> piece.steps.isNotEmpty() && piece.perKit > 0 }

    /** Kits que a OS ainda pode receber da fábrica: os encomendados menos os que estão com terceiros. */
    fun receivable(withPartners: Long) = quantity - withPartners

    /** Com [reserved] (o que já cobre cada material, `StockReservations.reserved`), a falta que resta; sem ele, a da liberação. */
    fun view(reserved: Map<UUID, Quantity>? = null, adjusted: Map<UUID, Quantity> = emptyMap()) = OrderView(
        id, number, productId, productCode, productName, version, quantity, createdAt, releasedAt, pieces, materials,
        closedAt, closureReason, output, status,
        shortages = (reserved?.let { remaining(it, adjusted) } ?: shortages).takeIf { status == OrderStatus.RELEASED }.orEmpty(),
        productSteps = productSteps,
        bundleLines = bundleLines,
    )

    /** Liberada e aberta, ficou com falta na liberação: espera as entradas dos materiais que faltaram (composição, 5.7). */
    val waits get() = status == OrderStatus.RELEASED && shortages.isNotEmpty()

    /**
     * O necessário de cada material mais a perda líquida da OS (Correção 1 da Fase 7): a soma dos ajustes do operador
     * ([adjusted], a perda positiva e a sobra negativa), nunca abaixo de zero. No material sem baixa automática (a OS antiga,
     * fora o que as etapas cobrem), o ajuste é o consumo informado e não soma.
     */
    private fun needed(material: OrderMaterial, adjusted: Map<UUID, Quantity>): Quantity {
        val lost = adjusted[material.materialId]?.takeIf { MaterialUse.isAutomatic(this, material) } ?: Quantity.ZERO
        return material.required + maxOf(lost, Quantity.ZERO)
    }

    /** Cada material de [among] que faltou na liberação, com o necessário dele (e a perda), enquanto a OS [waits]. */
    fun waiting(among: Set<UUID>, adjusted: Map<UUID, Quantity> = emptyMap()): List<WaitingReservation> =
        shortages.filter { waits && it.materialId in among }.map { short ->
            val material = materials.first { it.materialId == short.materialId }
            WaitingReservation(id, material.materialId, material.unitId, needed(material, adjusted))
        }

    /** A falta que resta de cada material que faltou na liberação: o necessário (e a perda) menos o que já o cobre. */
    fun remaining(reserved: Map<UUID, Quantity>, adjusted: Map<UUID, Quantity> = emptyMap()): List<MaterialShortage> =
        shortages.mapNotNull { short ->
            val required = needed(materials.first { it.materialId == short.materialId }, adjusted)
            (required - (reserved[short.materialId] ?: Quantity.ZERO)).takeIf { it > Quantity.ZERO }?.let { short.copy(quantity = it) }
        }

    /** A chave de criação escolhida pelo cliente só pode ser repetida com o mesmo produto, versão e lote. */
    fun requireCreatedWith(productId: UUID, version: Int, quantity: Int) = ensureNoConflict(
        this.productId == productId && this.version == version && this.quantity == quantity,
    ) { "Esta chave de OS já foi usada com outros dados" }

    /**
     * O custo final informado ao encerrar o intermediário, em reais até [Caps.DOCUMENT]; nulo sem o valor, quando o ERP
     * grava o que calcula ([ClosureCost], dia na fábrica, A2-23). Os demais produtos não o aceitam, e só quem vê o custo das OS
     * ([reading]) o informa.
     */
    fun finalCost(reading: RecordScope, totalCost: String?): Money? {
        if (totalCost == null) return null
        ensure(producesIntermediate) { "O custo final informado exige uma OS de intermediário" }
        if (!reading.allowsField(Permission.ORDERS_COSTS)) forbidden()
        val text = ensureNotNull(totalCost.takeIf { isMoneyText(it, Caps.DOCUMENT) }) {
            "Informe o custo total apurado da OS em reais, até ${Caps.text(Caps.DOCUMENT)}"
        }
        return Money.of(text.toBigDecimal())
    }

    /** Peça cadastrada de cada linha do roteiro. OS antigas sem `partId` recorrem à ficha publicada. */
    fun partOf(index: Int, legacy: () -> List<UUID?>): UUID =
        pieces[index].partId ?: checkNotNull(legacy()[index]) { "Peça do roteiro sem cadastro na ficha publicada" }

    /** As peças da linha [index] que quebraram no estoque enquanto a OS as guardava. */
    fun lost(index: Int): Long = lostParts.filter { it.pieceIndex == index }.sumOf { it.quantity.toLong() }

    /** OS antiga, com alguma linha do roteiro sem a peça cadastrada: a peça vem da ficha publicada. */
    fun lacksPartIds() = pieces.any { it.partId == null }

    /**
     * A OS antiga cujo andamento precisa das peças da ficha publicada: a que já tem separação ([separated]), também encerrada, e a
     * aberta de unidades com roteiro do produto, onde a primeira separação ainda vai entrar.
     */
    fun needsSheetParts(separated: Boolean) = lacksPartIds() && (separated || finishedLossAllowed && status != OrderStatus.CLOSED)

    /** A OS aberta que recebeu peças do estoque: ela as guarda mesmo sem apontamento. */
    fun holdsStockParts() = status == OrderStatus.RELEASED && stockParts.isNotEmpty()

    /**
     * As peças que o apontamento [report] pôs no estoque de peças ([completedParts]): o concluído na última etapa da peça, por
     * peça cadastrada. Vazio no intermediário, no roteiro do produto e nas outras etapas.
     */
    fun completedBy(report: StageReport, legacy: () -> List<UUID?>): Map<UUID, Long> {
        if (producesIntermediate) return emptyMap()
        val done = StepTotal(id, report.pieceIndex, report.stepIndex, report.quantity.toLong())
        return completedParts(listOf(this), mapOf(id to listOf(done))) { legacy() }.filterValues { it > 0 }
    }

    companion object {
        /**
         * Peças que chegaram à última etapa do roteiro, somadas entre as [orders] por peça cadastrada; o roteiro do produto não
         * conta. [progress] traz os apontamentos de cada OS; [legacy] dá as peças da ficha publicada de uma OS antiga.
         */
        fun completedParts(
            orders: List<ProductionOrder>,
            progress: Map<UUID, List<StepTotal>>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> = orders.flatMap { order ->
            progress[order.id].orEmpty().filter { it.step == order.pieces.getOrNull(it.piece)?.steps?.lastIndex }
                .map { order.partOf(it.piece) { legacy(order) } to it.amount }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }

        /**
         * Peças que os kits montaram, somadas entre as [orders] por peça cadastrada: em cada OS, os kits do roteiro dela, conferidos
         * ou tomados pelo roteiro do produto ([kits], de [ReceiptPolicy.routed]) × as peças por kit, até o que a peça tem na OS, o
         * concluído na última etapa ([progress]) mais as prontas do estoque que as separações não tiraram dela, que seguem no
         * saldo pronto até aqui. O resto, como o excedente, fica livre.
         */
        fun assembledParts(
            orders: List<OrderInWork>,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> = orders.filter { (kits[it.order.id] ?: 0) > 0 }.flatMap { work ->
            val order = work.order
            order.routedPieces().map { (index, _) ->
                val part = order.partOf(index) { legacy(order) }
                part to work.used(index, part, progress, kits)
            }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }

        /**
         * As peças dos kits separados que a 1ª etapa do roteiro do produto ou o terceiro tomou e nenhuma conferência nem perda levou
         * ([SeparatedKits.open]), por peça cadastrada (R2-07, decisão de 11/12/2026): saem da reserva das separações para as
         * usadas na montagem, como as do kit mandado ao terceiro. Como a separação, cada peça cadastrada da OS conta uma vez,
         * com as por kit da última linha dela.
         */
        fun separatedParts(
            orders: List<OrderInWork>,
            progress: Map<UUID, List<StepTotal>>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> = orders.flatMap { work ->
            val order = work.order
            val taken = ReceiptPolicy.out(work, progress.getOrDefault(order.id, emptyList()))
            val open = SeparatedKits.open(work.separations, taken).values.sum()
            order.pieces.indices.associate { order.partOf(it) { legacy(order) } to open * order.pieces[it].perKit }.toList()
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }.filterValues { it > 0 }

        /**
         * Por OS ainda aberta entre as [orders], as peças prontas do estoque que ela recebeu (A2-26) e as que ela concluiu na
         * última etapa (decisão de 30/12/2026), que nem os kits do roteiro dela nem as separações dela levaram, por peça cadastrada:
         * ficam reservadas para a OS até o encerramento devolvê-las ao livre. A separação leva as que tirou da OS quando foi
         * feita ([SeparatedKits.held], R2-07), e as dos kits que a OS já montou não estão mais ali.
         */
        fun heldParts(
            orders: List<OrderInWork>,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Map<UUID, Long>> = orders.filter { it.order.status == OrderStatus.RELEASED }.associate { work ->
            val order = work.order
            order.id to heldLines(work, progress, kits, legacy).groupBy({ it.partId }, { it.quantity })
                .mapValues { (_, amounts) -> amounts.sum() }
        }

        /** As mesmas [heldParts] da OS [work], linha a linha das peças dela. */
        fun heldLines(
            work: OrderInWork,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): List<HeldLine> = work.order.pieces.indices.filter { work.made(it, progress) > 0 }.map { index ->
            val part = work.order.partOf(index) { legacy(work.order) }
            HeldLine(index, part, work.left(index, part, progress) - work.used(index, part, progress, kits))
        }

        /**
         * A sobra do lote da OS [work] no encerramento, por peça cadastrada (A2-26 (2), decisão de 11/12/2026): as que ela ainda
         * guardava ([heldParts]), concluídas na última etapa ou prontas do estoque, que os kits do roteiro dela ([kits]) não levaram. As
         * separações em aberto não usam nada: o encerramento as cancela. Entra no estoque como "Sobra da OS",
         * que a reserva automática oferece às outras OS.
         */
        fun leftoverParts(
            work: OrderInWork,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> {
            val closing = work.separations.fold(work) { closed, separation -> closed.with(separation.copy(cancelled = true)) }
            return heldParts(listOf(closing), progress, kits, legacy).getOrDefault(work.order.id, emptyMap()).filterValues { it > 0 }
        }

        /**
         * O que a peça [index] tem na OS: o concluído na última etapa dela mais as prontas do estoque que a OS recebeu, sem as
         * que quebraram enquanto ela as guardava ([LostParts]).
         */
        private fun OrderInWork.made(index: Int, progress: Map<UUID, List<StepTotal>>): Long {
            val last = order.pieces[index].steps.lastIndex
            return StockParts.ready(order, index) - order.lost(index) +
                progress[order.id].orEmpty().filter { it.piece == index && it.step == last }.sumOf { it.amount }
        }

        /** Do que a peça [index] tem na OS ([made]), o que as separações não tiraram dela, que segue no saldo pronto até aqui. */
        private fun OrderInWork.left(index: Int, part: UUID, progress: Map<UUID, List<StepTotal>>): Long =
            maxOf(0, made(index, progress) - SeparatedKits.held(this, index, part))

        /** O que os kits do roteiro da OS ([kits]) levam da peça [index], até o que ela tem ([left]). */
        private fun OrderInWork.used(index: Int, part: UUID, progress: Map<UUID, List<StepTotal>>, kits: Map<UUID, Long>): Long =
            minOf(kits.getOrDefault(order.id, 0L) * order.pieces[index].perKit, left(index, part, progress))

        /** O lote de uma OS, de 1 a [Caps.KITS] como na criação: a prévia da falta recusa o lote que a criação recusaria. */
        fun lot(quantity: Int): Int {
            ensure(quantity in 1..Caps.KITS) { "Informe de 1 a ${Caps.KITS} unidades na OS" }
            return quantity
        }

        /**
         * Soma as linhas repetidas de um material e calcula a necessidade do lote dentro da precisão do estoque: a fração por
         * kit × os kits e, no insumo com rendimento, os ciclos inteiros de cada peça (composição, decisão 2).
         */
        fun materials(needs: List<MaterialNeed>, quantity: Int): List<OrderMaterial> = needs.groupBy { it.materialId }.map { (_, lines) ->
            val first = lines.first()
            val perKit = lines.fold(Quantity.ZERO) { sum, line -> sum + line.perKit }
            val loose = lines.fold(Quantity.ZERO) { sum, line -> sum + line.loosePerKit }
            val yielded = lines.flatMap { it.cuts }
                .sumOf { yieldedUnits(it.piecesPerKit.toLong() * quantity, it.piecesPerPlate, it.platesPerCut) }
            val required = loose.value * quantity.toBigDecimal() + yielded
            ensureNoConflict(required.fitsMaterialLedger()) {
                "A necessidade de ${first.name} excede a precisão do estoque. Revise a ficha ou o lote."
            }
            OrderMaterial(first.materialId, first.name, first.unitId, first.unitCode, perKit, Quantity.of(required))
        }
    }
}
