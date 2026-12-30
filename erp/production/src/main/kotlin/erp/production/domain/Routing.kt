package erp.production.domain

import erp.production.api.Consumption
import erp.production.api.ExcessDestination
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.PieceProgress
import erp.production.api.StageCard
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageTotal
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.keyed
import erp.shared.kernel.notFound
import java.math.BigDecimal
import java.util.UUID

/**
 * Saldo numérico de uma etapa, do lote e do excedente ([ExcessRules]); o contrato o leva como texto para não perder precisão no
 * navegador.
 */
internal data class StepBalance(
    val available: Long,
    val done: Long,
    val lost: Long,
    val excessAvailable: Long = 0,
    val excessDone: Long = 0,
    val excessLost: Long = 0,
    val fromStock: Long = 0,
    val withPartner: Long = 0,
)

/**
 * Saldo de cada etapa do roteiro. A etapa pode receber o volume concluído na anterior, descontadas as peças já apontadas nela;
 * a primeira etapa de cada peça recebe o lote inteiro. O roteiro do produto, quando existe, é o último trecho (índice igual
 * ao número de peças): a primeira etapa dele recebe os kits que as peças completaram, contados um a um. O apontamento
 * estornado não conta nos saldos nem no consumo. As peças do estoque ([StockParts]) saem do lote da primeira etapa e entram na
 * etapa delas; as prontas contam direto nos kits. As etapas feitas por terceiros seguem o [PartnerWork] (R1-07).
 */
object RoutingProgress {
    /** Saldos de cada etapa de cada peça e, por último, do roteiro do produto, pela ordem do roteiro. */
    internal fun balances(work: OrderInWork, reports: List<StageReport>): List<List<StepBalance>> {
        val order = work.order
        val byStep = reports.filterNot { it.reversed }.groupBy { it.pieceIndex to it.stepIndex }
        fun route(index: Int, steps: List<RouteStep>, start: Long, stock: Map<Int, Long> = emptyMap()): List<StepBalance> {
            var received = start
            var arriving: Long? = null
            return steps.indices.map { stepIndex ->
                val reported = byStep[index to stepIndex].orEmpty()
                val fromStock = stock[stepIndex] ?: 0
                val lot = PartnerWork.lot(work, index, stepIndex, received + fromStock, reported, fromStock)
                ExcessRules.balance(lot, reported, arriving).also {
                    received = lot.done
                    arriving = ExcessRules.following(reported)
                }
            }
        }
        val pieces = order.pieces.mapIndexed { index, piece ->
            val stock = StockParts.received(order, index)
            route(index, piece.steps, order.quantity.toLong() * piece.perKit - stock.values.sum(), stock)
        }
        if (order.productSteps.isEmpty()) return pieces
        // A2-31: os kits separados entram na 1ª etapa do produto, até completar o lote com os que as peças fecharam. T2-09: os
        // mandados ao terceiro na remessa por kit saem dela, os separados e os das peças da OS, como as peças mandadas saem da
        // etapa (R1-07).
        val kits = kits(work, pieces)
        val separated = minOf(SeparatedKits.of(work.separations), maxOf(0, order.quantity - kits))
        val start = kits + separated - AssemblyQueue.sent(work, reports, kits, separated)
        return pieces + listOf(AssemblyQueue.waiting(work, reports, separated, route(order.pieces.size, order.productSteps, start)))
    }

    /** Kits que as peças da OS já terminaram ([kits]), pelos apontamentos [reports]. */
    internal fun kits(work: OrderInWork, reports: List<StageReport>): Long = kits(work, balances(work, reports))

    /**
     * Kits que as peças já terminaram: em cada peça, o concluído na última etapa mais as prontas do estoque, dividido pela
     * quantidade por unidade; vale a peça mais atrasada. Sem nenhuma etapa nas peças, o lote inteiro; na OS de kit de produtos,
     * nenhum: as unidades vêm só das separações (ADR 0028). As peças que as separações tiraram da OS ([SeparatedKits.held],
     * A2-26 e R2-07), prontas do estoque ou concluídas nela, não fecham kits por aqui (A2-31); só a caixa ([boxed]) conta as
     * concluídas, porque sai uma vez, com o apontamento que as completou. As que quebraram no estoque enquanto a OS as guardava
     * ([ProductionOrder.lost]) não fecham kit, e a caixa delas não volta.
     */
    private fun kits(work: OrderInWork, balances: List<List<StepBalance>>, boxes: Boolean = false): Long = if (work.order.bundle) {
        0
    } else {
        work.order.pieces.zip(balances).withIndex().filter { (_, it) -> it.first.steps.isNotEmpty() && it.first.perKit > 0 }
            .minOfOrNull { (index, it) ->
                val ready = StockParts.ready(work.order, index) - SeparatedKits.held(work, index)
                val done = it.second.last().done - if (boxes) 0 else work.order.lost(index)
                (if (boxes) done + maxOf(0, ready) else maxOf(0, done + ready)) / it.first.perKit
            }
            ?: work.order.quantity.toLong()
    }

    /**
     * Unidades (kits, ou unidades do intermediário) que o roteiro já terminou: com roteiro do produto, o concluído na última
     * etapa dele; sem, os kits que as peças terminaram.
     */
    fun finished(work: OrderInWork, reports: List<StageReport>): Long {
        val balances = balances(work, reports)
        return balances.getOrNull(work.order.pieces.size)?.last()?.done ?: kits(work, balances)
    }

    /**
     * Dos kits [finished], os que levam a caixa da fábrica: todos, menos os que o terceiro devolveu da última etapa do roteiro do
     * produto, cujo material é dele (decisão de 22/12/2026).
     */
    internal fun boxed(work: OrderInWork, reports: List<StageReport>): Long {
        val route = work.order.productSteps
        val made = if (route.isEmpty()) kits(work, balances(work, reports), boxes = true) else finished(work, reports)
        return made - work.partner.steps.filter { PartnerWork.inProduct(work.order, it) && it.stepIndex == route.lastIndex }
            .sumOf { it.returned }
    }

    /**
     * O excedente pronto do produto intermediário, em unidades: o concluído na última etapa das peças, que entra pela conferência além
     * do lote. Nas outras OS (kit e produto com saída), zero: a peça pronta vai ao estoque de peças e nunca vira kit.
     */
    fun readyExcess(work: OrderInWork, reports: List<StageReport>): Long {
        val order = work.order
        if (!order.producesIntermediateProduct || order.productSteps.isNotEmpty()) return 0
        // A peça do produto intermediário é uma por unidade (IntermediateProductSheet.production): o excedente dela já está em unidades.
        return balances(work, reports).take(order.pieces.size).minOfOrNull { it.lastOrNull()?.excessDone ?: 0 } ?: 0
    }

    /** O destino do excedente digitado, pela chave; sem chave, nenhum. */
    fun excessDestination(key: String?): ExcessDestination? =
        key?.let { ensureNotNull(keyed<ExcessDestination>(it)) { "Destino do excedente inválido" } }

    /** O apontamento manda excedente ao estoque de peças ([ExcessRules.toStock]). */
    fun excessStock(order: ProductionOrder, command: StageCommand): Boolean = ExcessRules.toStock(order, command)

    /**
     * O andamento da OS: o saldo de cada etapa e, por material, a reserva inicial, o consumo e a reserva restante, que é a que
     * o Estoque ainda guarda para a OS ([left]): o reservado menos o baixado e o que voltou ao livre (as peças do estoque, a perda
     * que passou da reserva, o encerramento). O material sem reserva não tem reserva restante. A reserva inicial é a que o
     * Estoque reservou ([initial]), no máximo o necessário: o que as peças do estoque pouparam nunca foi reservado, e o
     * material sem linha de reserva não teve nenhuma (achado 12 do manual). Na OS liberada com falta, enquanto ela espera, a
     * falta que resta ([ProductionOrder.remaining], pelo [covered], `StockReservations.reserved`) vem no material. A baixa
     * automática é a soma do previsto de cada apontamento: a caixa que sai na chegada das peças ([StockParts.directDebit]) não
     * é de nenhum deles, e por isso não vira sobra nem esconde perda.
     */
    fun of(
        work: OrderInWork,
        reports: List<StageReport>,
        left: Map<UUID, Quantity> = emptyMap(),
        covered: Map<UUID, Quantity>? = null,
        initial: Map<UUID, Quantity>? = covered,
    ): Execution {
        val order = work.order
        ensureNoConflict(order.releasedAt != null) { "Libere a OS antes de iniciar o roteiro" }
        val pieces = balances(work, reports).mapIndexed { pieceIndex, steps ->
            val piece = order.pieces.getOrNull(pieceIndex)
            val route = piece?.steps ?: order.productSteps
            val stock = StockParts.received(order, pieceIndex)
            PieceProgress(
                pieceIndex,
                piece?.name ?: order.productName,
                Quantity.of((order.quantity.toLong() * (piece?.perKit ?: 1)).toBigDecimal()),
                steps.mapIndexed { stepIndex, step ->
                    StageProgress(
                        stepIndex,
                        route[stepIndex].name,
                        Quantity.of(step.available.toBigDecimal()),
                        Quantity.of(step.done.toBigDecimal()),
                        lost = Quantity.of(step.lost.toBigDecimal()),
                        sectorId = route[stepIndex].sectorId,
                        parameters = route[stepIndex].parameters,
                        planned = PlannedMaterials.plan(work, reports, pieceIndex, stepIndex, step.available, step.excessAvailable),
                        excess = Quantity.of(step.excessAvailable.toBigDecimal()),
                        fromStock = Quantity.of(step.fromStock.toBigDecimal()),
                        coveredByStock = Quantity.of(stock.filterKeys { it > stepIndex }.values.sum().toBigDecimal()),
                        withPartner = Quantity.of(step.withPartner.toBigDecimal()),
                    )
                },
                product = piece == null,
            )
        }
        val live = reports.filterNot { it.reversed }
        val consumed = ReportMaterials.total(order, live) { it.consumption }
        val automatic = ReportMaterials.total(order, live) { it.planned }
        val adjusted = consumed.mapValues { (id, used) -> used - automatic.getValue(id) }
        val missing = covered?.takeIf { order.waits }?.let { order.remaining(it, adjusted) }.orEmpty().associateBy { it.materialId }
        val materials = order.materials.map { material ->
            val id = material.materialId
            MaterialProgress(
                id,
                material.name,
                material.unitCode,
                if (initial == null) material.required else minOf(initial[id] ?: Quantity.ZERO, material.required),
                consumed.getValue(id),
                left[id] ?: Quantity.ZERO,
                automatic.getValue(id).takeIf { MaterialUse.isAutomatic(order, material) },
                adjusted.getValue(id),
                missing[id]?.quantity,
            )
        }
        return Execution(
            order.id, order.number, order.productName, order.quantity, order.version, pieces, materials, reports,
            productId = order.productId, intermediateProduct = order.producesIntermediateProduct,
        )
    }

    /**
     * Valida um apontamento contra o saldo atual. Devolve falso quando a mesma chave já registrou os mesmos dados: o consumo
     * real, em qualquer ordem da lista, com o previsto refeito sobre os apontamentos anteriores a ela (a versão anterior manda o
     * ajuste). O chamador mantém o bloqueio da OS até gravar o apontamento e o consumo.
     */
    fun accepts(work: OrderInWork, before: Execution, request: UUID, command: StageCommand): Boolean {
        val order = work.order
        val listed = command.consumption.map { it.materialId } + listOfNotNull(command.adjustment?.materialId)
        ensureNoConflict(listed.size == listed.toSet().size) { "Material repetido no apontamento" }
        if (listed.any { id -> order.materials.none { it.materialId == id } }) conflict("Material ausente na ficha da OS")
        val replayed = before.reports.indexOfFirst { it.requestId == request }
        if (replayed >= 0) {
            ensureNoConflict(sameReport(work, before.reports.drop(replayed + 1), before.reports[replayed], command)) {
                "Chave de apontamento reutilizada com outros dados"
            }
            return false
        }
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val step = ensureNotNull(balances(work, before.reports).getOrNull(command.pieceIndex)?.getOrNull(command.stepIndex)) {
            "Etapa ausente no roteiro da peça"
        }
        val counts = listOf(command.quantity, command.lost, command.excess, command.excessLost)
        ensure(counts.all { it >= 0 } && counts.sumOf { it.toLong() } > 0) { "Informe as peças concluídas ou a perda" }
        ensureNoConflict(command.quantity.toLong() + command.lost <= step.available) {
            "Peças concluídas e perdidas acima do saldo disponível nesta etapa (${step.available})"
        }
        ExcessRules.requireValid(order, step, command)
        return true
    }

    /**
     * Valida o estorno [request] do apontamento [report]. Devolve falso quando a mesma chave já estornou o mesmo apontamento
     * ([reversals]: chave do estorno → apontamento). As peças do apontamento já seguiram no roteiro quando, sem ele, alguma
     * etapa fica com saldo negativo, no lote ou no excedente que ele mandou seguir, ou a conferência da OS tirou do roteiro mais
     * do que ele termina: [unchecked] dá, para o total terminado, o que sobra dele depois da conferência ([ReceiptPolicy.unchecked]
     * nos kits). Na mesma etapa, estorna-se do mais novo para o mais antigo ([reports] vem do mais novo), com ou sem excedente:
     * o previsto de cada apontamento conta os anteriores, e o insumo com rendimento, que sai por ciclo inteiro, pode ter sido pago só
     * pelo mais antigo (revisão final da Economia, I1).
     */
    fun acceptsReversal(
        work: OrderInWork,
        reports: List<StageReport>,
        reversals: Map<UUID, UUID>,
        request: UUID,
        report: UUID,
        unchecked: (Long) -> Long,
    ): Boolean {
        reversals[request]?.let { reversed ->
            ensureNoConflict(reversed == report) { "Chave de estorno reutilizada com outros dados" }
            return false
        }
        val order = work.order
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val target = reports.find { it.requestId == report } ?: notFound("Apontamento ausente nesta OS")
        ensureNoConflict(!target.reversed) { "Apontamento já estornado" }
        val after = reports.map { if (it.requestId == report) it.copy(reversed = true) else it }
        val covered = balances(work, after).flatten().all { it.available >= 0 && it.excessAvailable >= 0 }
        ensureNoConflict(covered && unchecked(finished(work, after) + readyExcess(work, after)) >= 0) {
            (if (target.pieceIndex == order.pieces.size) "As unidades" else "As peças") + " deste apontamento já seguiram no roteiro"
        }
        val newer = reports.takeWhile { it.requestId != report }
        ensureNoConflict(newer.none { !it.reversed && it.pieceIndex == target.pieceIndex && it.stepIndex == target.stepIndex }) {
            "Estorne antes os apontamentos mais recentes desta etapa"
        }
        val kits = boxed(work, after) to boxed(work, reports)
        if (kits.first < kits.second) undoesKits(work, target, newer, kits)
        return true
    }

    /**
     * O estorno que derruba [kits] terminados (depois e antes) só vale para quem os terminou, porque a caixa (item direto) saiu
     * com ele: com apontamento vivo mais novo numa última etapa, foi esse que terminou; com peças prontas do estoque ou
     * devolvidas pelo terceiro, a chegada delas paga a caixa dos kits que completa, e o [target] só desfaz os kits cuja caixa
     * levou. Senão o novo apontamento a levaria de novo.
     */
    private fun undoesKits(work: OrderInWork, target: StageReport, newer: List<StageReport>, kits: Pair<Long, Long>) {
        val order = work.order
        fun last(report: StageReport) =
            report.stepIndex == (order.pieces.getOrNull(report.pieceIndex)?.steps ?: order.productSteps).lastIndex
        // O apontamento só de excedente não termina kit: não segura o estorno.
        ensureNoConflict(newer.none { !it.reversed && it.quantity > 0 && last(it) }) {
            "Estorne antes o apontamento mais recente que terminou unidades"
        }
        val fromStock = order.pieces.indices.any { StockParts.ready(order, it) > 0 }
        if (!fromStock && !PartnerWork.completesKits(work)) return
        val paid = target.consumption.associate { it.materialId to it.quantity.value }
        val undone = MaterialUse.direct(order, kits.first, kits.second)
        ensureNoConflict(undone.all { (material, boxes) -> (paid[material] ?: BigDecimal.ZERO) >= boxes }) {
            (if (fromStock) "As peças prontas do estoque" else "As peças devolvidas pelo terceiro") +
                " já completaram unidades com este apontamento, e essa entrada não se estorna: " +
                "lance as peças que faltam em Estoque › Peças como Perda confirmada, " +
                "e a diferença de material como perda ao encerrar a OS"
        }
    }

    /**
     * O apontamento gravado [recorded] tem as mesmas peças, o mesmo excedente e o mesmo consumo real do [command]; [earlier] veio
     * antes dele. O tempo não conta: depois que o apontamento consumiu o início, a repetição chega sem o tempo e devolve o gravado.
     */
    private fun sameReport(work: OrderInWork, earlier: List<StageReport>, recorded: StageReport, command: StageCommand): Boolean {
        val same = with(recorded) {
            StageCommand(pieceIndex, stepIndex, quantity, lost = lost, excess = excess, excessLost = excessLost, excessTo = excessTo)
        }
        if (same != command.copy(consumption = emptyList(), adjustment = null, typedMinutes = null)) return false
        val actual = ReportMaterials.of(work, earlier, command).map { Consumption(it.materialId, it.actual) }
        return ReportMaterials.used(actual) == ReportMaterials.used(recorded.consumption)
    }

    /**
     * Conserva cada saldo do Kanban. A coluna é a etapa pelo nome, separada entre peças e roteiro do produto, na ordem dos
     * roteiros ([stageOrder]); as colunas do produto vêm depois das das peças. A coluna sem etapa reúne o que passou pela última operação: com roteiro do produto,
     * só os kits da última etapa dele, porque as peças que fecharam o kit já aparecem na primeira etapa do produto. A etapa
     * com só excedente disponível também tem cartão.
     */
    fun columns(board: List<Execution>): List<StageTotal> {
        val stages = mutableMapOf<Pair<Boolean, String>, MutableList<StageCard>>()
        for (order in board) {
            for (piece in order.pieces) {
                for (step in piece.steps) {
                    val cards = stages.getOrPut(piece.product to step.name) { mutableListOf() }
                    if (!step.available.isZero || !step.excess.isZero) cards.add(card(order, piece, step, step.available))
                }
            }
        }
        val finished = board.flatMap { order ->
            val routed = order.pieces.any { it.product }
            order.pieces.filter { it.product == routed }.mapNotNull { piece ->
                piece.steps.lastOrNull()?.takeUnless { it.completed.isZero }?.let { card(order, piece, it, it.completed, finished = true) }
            }
        }
        val totals = board.stageOrder().map { key -> StageTotal(key.second, stages.getValue(key), key.first) }
        return if (totals.isEmpty()) totals else totals + StageTotal(null, finished)
    }

    /** O cartão da coluna final ([finished]) não tem etapa nem excedente; o setor segue sendo o da última etapa. */
    private fun card(order: Execution, piece: PieceProgress, step: StageProgress, quantity: Quantity, finished: Boolean = false) =
        StageCard(
            order.orderId,
            order.number,
            piece.pieceIndex,
            piece.name,
            step.stepIndex.takeUnless { finished },
            quantity,
            piece.product,
            step.sectorId,
            step.excess.takeUnless { finished } ?: Quantity.ZERO,
        )
}
