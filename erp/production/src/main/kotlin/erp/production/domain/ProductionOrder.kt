package erp.production.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.PublishedCut
import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.production.api.PartnerStep
import erp.production.api.StageReport
import erp.production.api.routeAt
import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.fitsMaterialLedger
import erp.shared.kernel.forbidden
import erp.shared.kernel.isMoneyText
import erp.stock.api.Separation
import erp.stock.api.StockPart
import erp.stock.api.WaitingReservation
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

/** Progresso de uma linha do roteiro: OS, peça, etapa, quantidade apontada e perdida ([lost]). */
data class StepTotal(val order: UUID, val piece: Int, val step: Int, val amount: Long, val lost: Long = 0)

/**
 * Material da OS diante do saldo livre do Estoque: o necessário, o disponível e a falta (composição, 5.4). Na prévia da
 * liberação, [spared] é o que as peças livres do estoque que a OS receberia poupam: a falta é o necessário menos o poupado e
 * o disponível. O produto do kit de produtos (ADR 0028) entra na mesma conta, com o [unitCode] vazio: conta-se em unidades.
 */
data class MaterialAvailability(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val required: Quantity,
    val available: Quantity,
    val shortage: Quantity,
    val spared: Quantity = Quantity.ZERO,
)

/**
 * Uma OS aberta de um subproduto, para a faixa de falta avisar dela antes de oferecer outra (dia na fábrica, A2-14), com o que
 * ela ainda entrega ([remaining]): a em rascunho, o lote; a liberada, o que resta a conferir (R2-05).
 */
data class OpenOrder(val id: UUID, val number: Long, val quantity: Int, val status: OrderStatus, val remaining: Int)

/**
 * Linha de material da ficha publicada, antes de multiplicar pelo lote. No insumo com rendimento das peças (composição,
 * decisão 2), [cuts] traz o ciclo de cada peça e [loosePerKit] só a parte sem rendimento; nos demais, [loosePerKit] é [perKit].
 */
data class MaterialNeed(
    val materialId: UUID,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perKit: Quantity,
    val loosePerKit: Quantity = perKit,
    val cuts: List<PublishedCut> = emptyList(),
) {
    companion object {
        /**
         * O necessário, o disponível ([available]; sem valor, zero) e a falta de cada material da OS (composição, 5.3). O livre
         * negativo (Economia) não cobre nada e não aumenta a falta: ela nunca passa do necessário.
         */
        fun availability(materials: List<OrderMaterial>, available: Map<UUID, Quantity>): List<MaterialAvailability> =
            materials.map { material ->
                val free = available[material.materialId] ?: Quantity.ZERO
                val missing = uncovered(material.required, free)
                MaterialAvailability(material.materialId, material.name, material.unitCode, material.required, free, missing)
            }

        /** O que o disponível [free] não cobre do [required]. */
        internal fun uncovered(required: Quantity, free: Quantity): Quantity =
            (required - maxOf(free, Quantity.ZERO)).takeIf { it > Quantity.ZERO } ?: Quantity.ZERO

        /** Só os materiais que [available] não cobre, com o que falta de cada um. */
        fun shortage(materials: List<OrderMaterial>, available: Map<UUID, Quantity>): List<MaterialShortage> =
            availability(materials, available).filterNot { it.shortage.isZero }
                .map { MaterialShortage(it.materialId, it.name, it.unitCode, it.shortage) }
    }
}

/**
 * Quanto [pieces] peças levam do insumo que rende [perUnit] peças por unidade (ADR 0022): os ciclos inteiros de [perCycle]
 * unidades que as cobrem ou, sem ciclo, a fração exata, dividida só aqui, nas seis casas do estoque. A reserva e a baixa usam a
 * mesma conta, sobre o total das peças, e por isso a OS inteira consome o que reservou.
 */
internal fun yieldedUnits(pieces: Long, perUnit: Int, perCycle: Int?): BigDecimal =
    perCycle?.let { (Math.ceilDiv(pieces, perUnit.toLong() * it) * it).toBigDecimal() }
        ?: pieces.toBigDecimal().divide(perUnit.toBigDecimal(), Limits.LEDGER_SCALE, RoundingMode.HALF_UP)

/**
 * Ordem de produção. Fixa o roteiro e os materiais da ficha publicada; a liberação reserva os materiais e o encerramento
 * devolve a reserva restante. Uma OS com `output` abastece um intermediário no estoque em vez de kits acabados.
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
    /**
     * As separações do Planejamento ([SeparatedKits]), cujos kits entram na 1ª etapa do roteiro do produto (A2-31). Não ficam
     * gravadas na OS: quem lê o roteiro as traz do Estoque ([withSeparations]).
     */
    val separations: List<Separation> = emptyList(),
    /** As etapas feitas por terceiros ([PartnerWork], R1-07). Não fica gravado na OS: quem lê o roteiro o traz de Terceiros. */
    val partnerSteps: List<PartnerStep> = emptyList(),
    /**
     * Os kits mandados na remessa por kit (lotes e complementos): levam as prontas da OS (R1-07, decisão de 11/12/2026). Como
     * [partnerSteps], vem de Terceiros ([withPartners]).
     */
    val sentKits: Long = 0,
    /** Dos [sentKits], os que ainda estão com o terceiro. */
    val awayKits: Long = 0,
    /** Dos [sentKits], os que se perderam lá. */
    val partnerLostKits: Long = 0,
    /** Kit de produtos (ADR 0028): os produtos por unidade do kit, que a OS recebe só pela separação ([SeparatedKits]). */
    val bundleLines: List<OrderBundleLine> = emptyList(),
    /**
     * As unidades que terminaram o roteiro do produto e se perderam sem conferência (A1), apontadas na conferência. Não fica na
     * linha da OS: quem confere a lê ([withFinishedLoss]).
     */
    val finishedLost: Long = 0,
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

    /** O encerramento que vai acontecer agora grava o custo final: o intermediário ainda liberado, não a repetição. */
    val closesWithCost get() = producesIntermediate && status == OrderStatus.RELEASED

    /**
     * OS de subproduto: produz o próprio subproduto, numa peça sem cadastro. O produto com saída também é de intermediário,
     * mas a peça dele é cadastrada e o excedente dela segue a rota do kit.
     */
    val producesSubproduct get() = output?.materialId == productId

    /** A OS com as [separations] dela. */
    fun withSeparations(separations: List<Separation>) = copy(separations = separations)

    /** A OS com o que terceiros fazem nela: as etapas das peças ([partnerSteps]) e os kits da remessa por kit ([sentKits]). */
    fun withPartners(steps: List<PartnerStep>): ProductionOrder {
        val (kits, pieces) = steps.partition { PartnerWork.wholeKit(it) }
        val lost = kits.sumOf { it.lost }
        return copy(
            partnerSteps = pieces,
            sentKits = kits.sumOf { it.sent },
            awayKits = kits.sumOf { it.sent - it.returned } - lost,
            partnerLostKits = lost,
        )
    }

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
     * Decide o encerramento. Devolve falso quando a OS já foi encerrada com o mesmo motivo (repetição idempotente).
     * O custo total só existe para intermediários, e kits ou peças ainda com terceiros ([PartnerWork.pending]) impedem o
     * encerramento.
     */
    fun close(reason: String, totalCost: String?, externalKits: Long): Boolean {
        if (!producesIntermediate) ensure(totalCost == null) { "O custo final informado exige uma OS de intermediário" }
        if (closureReason == reason) return false
        ensureNoConflict(status == OrderStatus.RELEASED) { "A OS deve estar liberada" }
        ensureNoConflict(externalKits <= 0) { "Há produtos desta OS aguardando entrega de terceiros" }
        val away = PartnerWork.pending(this)
        ensureNoConflict(away.isEmpty()) {
            if (away.all { PartnerWork.inProduct(this, it) }) "Há produtos desta OS com terceiros" else "Há peças desta OS com terceiros"
        }
        return true
    }

    /**
     * O custo final informado ao encerrar o intermediário, em reais até [Caps.DOCUMENT]; nulo para os demais produtos e sem o
     * valor, quando o ERP grava o que calcula ([ClosureCost], dia na fábrica, A2-23). Só quem vê o custo das OS ([reading]) o
     * informa.
     */
    fun finalCost(reading: RecordScope, totalCost: String?): Money? {
        if (!producesIntermediate || totalCost == null) return null
        if (!reading.allowsField(Permission.ORDERS_COSTS)) forbidden()
        val text = ensureNotNull(totalCost.takeIf { isMoneyText(it, Caps.DOCUMENT) }) {
            "Informe o custo total apurado da OS em reais, até ${Caps.text(Caps.DOCUMENT)}"
        }
        return Money.of(text.toBigDecimal())
    }

    /** Peça cadastrada de cada linha do roteiro. OS antigas sem `partId` recorrem à ficha publicada. */
    fun partOf(index: Int, legacy: () -> List<UUID?>): UUID =
        pieces[index].partId ?: checkNotNull(legacy()[index]) { "Peça do roteiro sem cadastro na ficha publicada" }

    /** OS antiga, com alguma linha do roteiro sem a peça cadastrada: a peça vem da ficha publicada. */
    fun lacksPartIds() = pieces.any { it.partId == null }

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
         * concluído na última etapa ([progress]) mais as prontas do estoque que as [separations] não tiraram dela, que seguem no
         * saldo pronto até aqui. O resto, como o excedente, fica livre.
         */
        fun assembledParts(
            orders: List<ProductionOrder>,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            separations: Map<UUID, List<Separation>>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> = orders.filter { (kits[it.id] ?: 0) > 0 }.flatMap { order ->
            order.routedPieces().map { (index, _) ->
                order.partOf(index) { legacy(order) } to order.used(index, progress, kits, separations[order.id].orEmpty()).second
            }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }

        /**
         * As peças dos kits separados que a 1ª etapa do roteiro do produto ou o terceiro tomou e nenhuma conferência nem perda levou
         * ([SeparatedKits.open]), por peça cadastrada (R2-07, decisão de 11/12/2026): saem da reserva das separações para as
         * usadas na montagem, como as do kit mandado ao terceiro. Como a separação, cada peça cadastrada da OS conta uma vez,
         * com as por kit da última linha dela.
         */
        fun separatedParts(
            orders: List<ProductionOrder>,
            progress: Map<UUID, List<StepTotal>>,
            separations: Map<UUID, List<Separation>>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> = orders.flatMap { order ->
            val taken = ReceiptPolicy.out(order, progress.getOrDefault(order.id, emptyList()))
            val open = SeparatedKits.open(separations.getOrDefault(order.id, emptyList()), taken).values.sum()
            order.pieces.indices.associate { order.partOf(it) { legacy(order) } to open * order.pieces[it].perKit }.toList()
        }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }.filterValues { it > 0 }

        /**
         * Por OS ainda aberta entre as [orders], as peças prontas do estoque que ela recebeu e que nem os kits do roteiro dela nem
         * as [separations] dela levaram, por peça cadastrada: ficam reservadas para a OS (A2-26) até o encerramento devolvê-las
         * ao livre. O kit do roteiro leva primeiro o concluído na última etapa ([assembledParts]), depois as prontas; a separação
         * leva as que tirou da OS quando foi feita ([SeparatedKits.held], R2-07), e as dos kits que a OS já montou não estão mais
         * ali.
         */
        fun heldParts(
            orders: List<ProductionOrder>,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            separations: Map<UUID, List<Separation>>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Map<UUID, Long>> = orders.filter { it.status == OrderStatus.RELEASED }.associate { order ->
            val separated = separations[order.id].orEmpty()
            order.id to order.pieces.indices.filter { StockParts.ready(order, it) > 0 }.map { index ->
                val (done, used) = order.used(index, progress, kits, separated)
                val left = StockParts.ready(order, index) - SeparatedKits.held(order, separated, index) - maxOf(0, used - done)
                order.partOf(index) { legacy(order) } to maxOf(0, left)
            }.groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }
        }

        /**
         * A sobra do lote da OS [order] no encerramento, por peça cadastrada (A2-26 (2), decisão de 11/12/2026): as concluídas na
         * última etapa que os kits do roteiro dela ([kits]) não levaram e as prontas do estoque que ela ainda guardava
         * ([heldParts]). As [separations] em aberto não usam nada: o encerramento as cancela. Entra no estoque como "Sobra da OS",
         * que a reserva automática oferece às outras OS.
         */
        fun leftoverParts(
            order: ProductionOrder,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            separations: List<Separation>,
            legacy: (ProductionOrder) -> List<UUID?>,
        ): Map<UUID, Long> {
            val closing = mapOf(order.id to separations.map { it.copy(cancelled = true) })
            val held = heldParts(listOf(order), progress, kits, closing, legacy).getOrDefault(order.id, emptyMap())
            val done = order.routedPieces().map { (index, _) ->
                val (finished, used) = order.used(index, progress, kits, closing.getValue(order.id))
                order.partOf(index) { legacy(order) } to maxOf(0, finished - used)
            }
            return (done + held.toList()).groupBy({ it.first }, { it.second }).mapValues { (_, amounts) -> amounts.sum() }
                .filterValues { it > 0 }
        }

        /**
         * O concluído na última etapa da peça [index] e o que os kits do roteiro da OS ([kits]) levam dela: até o concluído mais
         * as prontas do estoque que as [separations] não tiraram dela, que seguem no saldo pronto até aqui.
         */
        private fun ProductionOrder.used(
            index: Int,
            progress: Map<UUID, List<StepTotal>>,
            kits: Map<UUID, Long>,
            separations: List<Separation>,
        ): Pair<Long, Long> {
            val piece = pieces[index]
            val done = progress[id].orEmpty().filter { it.piece == index && it.step == piece.steps.lastIndex }.sumOf { it.amount }
            val ready = StockParts.ready(this, index) - SeparatedKits.held(this, separations, index)
            return done to minOf(kits.getOrDefault(id, 0L) * piece.perKit, done + ready)
        }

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
