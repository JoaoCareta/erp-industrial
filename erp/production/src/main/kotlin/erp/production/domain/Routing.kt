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
 * Apontamento de etapa: peças concluídas seguem para a próxima etapa; peças perdidas saem do roteiro. [consumption] é o consumo
 * real de cada material; [adjustment], o objeto único da versão anterior, o ajuste com sinal sobre o previsto de um material.
 * [excess], [excessLost] e [excessTo] são o excedente ([ExcessRules]), além do lote.
 */
data class StageCommand(
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val consumption: List<Consumption> = emptyList(),
    val lost: Int = 0,
    val adjustment: Consumption? = null,
    val excess: Int = 0,
    val excessLost: Int = 0,
    val excessTo: ExcessDestination? = null,
)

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
)

/**
 * Saldo de cada etapa do roteiro. A etapa pode receber o volume concluído na anterior, descontadas as peças já apontadas nela;
 * a primeira etapa de cada peça recebe o lote inteiro. O roteiro do produto, quando existe, é o último trecho (índice igual
 * ao número de peças): a primeira etapa dele recebe os kits que as peças completaram, contados um a um. O apontamento
 * estornado não conta nos saldos nem no consumo. As peças do estoque ([StockParts]) saem do lote da primeira etapa e entram na
 * etapa delas; as prontas contam direto nos kits.
 */
object RoutingProgress {
    /** Saldos de cada etapa de cada peça e, por último, do roteiro do produto, pela ordem do roteiro. */
    internal fun balances(order: ProductionOrder, reports: List<StageReport>): List<List<StepBalance>> {
        val byStep = reports.filterNot { it.reversed }.groupBy { it.pieceIndex to it.stepIndex }
        fun route(index: Int, steps: List<RouteStep>, start: Long, stock: Map<Int, Long> = emptyMap()): List<StepBalance> {
            var received = start
            var arriving: Long? = null
            return steps.indices.map { stepIndex ->
                val work = byStep[index to stepIndex].orEmpty()
                val done = work.sumOf { it.quantity.toLong() }
                val discarded = work.sumOf { it.lost.toLong() }
                val fromStock = stock[stepIndex] ?: 0
                val lot = StepBalance(received + fromStock - done - discarded, done, discarded, fromStock = fromStock)
                ExcessRules.balance(lot, work, arriving).also {
                    received = done
                    arriving = ExcessRules.following(work)
                }
            }
        }
        val pieces = order.pieces.mapIndexed { index, piece ->
            val stock = StockParts.received(order, index)
            route(index, piece.steps, order.quantity.toLong() * piece.perKit - stock.values.sum(), stock)
        }
        if (order.productSteps.isEmpty()) return pieces
        // A2-31: os kits separados entram na 1ª etapa do produto, até completar o lote com os que as peças fecharam.
        val kits = kits(order, pieces, order.separatedKits)
        val separated = minOf(order.separatedKits, maxOf(0, order.quantity - kits))
        return pieces + listOf(route(order.pieces.size, order.productSteps, kits, mapOf(0 to separated)))
    }

    /**
     * Kits que as peças já terminaram: em cada peça, o concluído na última etapa mais as prontas do estoque, dividido pela
     * quantidade por unidade; vale a peça mais atrasada. Sem nenhuma etapa nas peças, o lote inteiro. Os [separated] kits
     * separados levam primeiro as prontas da OS (A2-26), que deixam de fechar kits por aqui (A2-31).
     */
    private fun kits(order: ProductionOrder, balances: List<List<StepBalance>>, separated: Long = 0): Long =
        order.pieces.zip(balances).withIndex().filter { (_, it) -> it.first.steps.isNotEmpty() && it.first.perKit > 0 }
            .minOfOrNull { (index, it) ->
                (it.second.last().done + maxOf(0, StockParts.ready(order, index) - separated * it.first.perKit)) / it.first.perKit
            }
            ?: order.quantity.toLong()

    /**
     * Unidades (kits, ou unidades do intermediário) que o roteiro já terminou: com roteiro do produto, o concluído na última
     * etapa dele; sem, os kits que as peças terminaram.
     */
    fun finished(order: ProductionOrder, reports: List<StageReport>): Long {
        val balances = balances(order, reports)
        return balances.getOrNull(order.pieces.size)?.last()?.done ?: kits(order, balances)
    }

    /**
     * Unidades do lote que o roteiro ainda entrega (dia na fábrica, A2-20): o lote menos o que se perdeu nele. Em cada peça, o
     * que sobrou dela no lote dividido pela quantidade por unidade, valendo a mais atrasada; o kit perdido no roteiro do produto
     * sai uma vez. A perda do excedente não conta: o excedente é além do lote.
     */
    fun attainable(order: ProductionOrder, reports: List<StageReport>): Long {
        val lost = reports.filterNot { it.reversed }.groupBy { it.pieceIndex }.mapValues { (_, work) -> work.sumOf { it.lost.toLong() } }
        val lot = order.quantity.toLong()
        val kits = order.pieces.withIndex().filter { (_, piece) -> piece.steps.isNotEmpty() && piece.perKit > 0 }
            .minOfOrNull { (index, piece) -> (lot * piece.perKit - (lost[index] ?: 0)) / piece.perKit } ?: lot
        return (kits - (lost[order.pieces.size] ?: 0)).coerceAtLeast(0)
    }

    /**
     * O excedente pronto do subproduto, em unidades: o concluído na última etapa das peças, que entra pela conferência além
     * do lote. Nas outras OS (kit e produto com saída), zero: a peça pronta vai ao estoque de peças e nunca vira kit.
     */
    fun readyExcess(order: ProductionOrder, reports: List<StageReport>): Long {
        if (!order.producesSubproduct || order.productSteps.isNotEmpty()) return 0
        // A peça do subproduto é uma por unidade (SubproductSheet.production): o excedente dela já está em unidades.
        return balances(order, reports).take(order.pieces.size).minOfOrNull { it.lastOrNull()?.excessDone ?: 0 } ?: 0
    }

    /** O destino do excedente digitado, pela chave; sem chave, nenhum. */
    fun excessDestination(key: String?): ExcessDestination? =
        key?.let { ensureNotNull(keyed<ExcessDestination>(it)) { "Destino do excedente inválido" } }

    /** O apontamento manda excedente ao estoque de peças ([ExcessRules.toStock]). */
    fun excessStock(order: ProductionOrder, command: StageCommand): Boolean = ExcessRules.toStock(order, command)

    /**
     * O andamento da OS: o saldo de cada etapa e, por material, a reserva inicial, o consumo e a reserva restante, que é a que
     * o Estoque ainda guarda para a OS ([left]): o reservado menos o baixado e o que voltou ao livre (as peças do estoque, a perda
     * que passou da reserva, o encerramento). O material sem reserva não tem reserva restante. Na OS liberada com falta, a
     * reserva inicial do material que faltou é a que o Estoque cobriu ([covered], `StockReservations.reserved`), no máximo o
     * necessário, e, enquanto a OS espera, a falta que resta ([ProductionOrder.remaining]) vem no material.
     */
    fun of(
        order: ProductionOrder,
        reports: List<StageReport>,
        left: Map<UUID, Quantity> = emptyMap(),
        covered: Map<UUID, Quantity>? = null,
    ): Execution {
        ensureNoConflict(order.releasedAt != null) { "Libere a OS antes de iniciar o roteiro" }
        val pieces = balances(order, reports).mapIndexed { pieceIndex, steps ->
            val piece = order.pieces.getOrNull(pieceIndex)
            val route = piece?.steps ?: order.productSteps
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
                        planned = PlannedMaterials.plan(order, reports, pieceIndex, stepIndex, step.available, step.excessAvailable),
                        excess = Quantity.of(step.excessAvailable.toBigDecimal()),
                        fromStock = Quantity.of(step.fromStock.toBigDecimal()),
                    )
                },
                product = piece == null,
            )
        }
        val live = reports.filterNot { it.reversed }
        val consumed = live.flatMap { it.consumption }.groupBy { it.materialId }
            .mapValues { (_, uses) -> uses.fold(Quantity.ZERO) { sum, use -> sum + use.quantity } }
        val automatic = MaterialUse.automatic(order, live)
        val auto = order.materials.associate { it.materialId to Quantity.of(automatic[it.materialId] ?: BigDecimal.ZERO) }
        val adjusted = auto.mapValues { (id, automated) -> consumed.getOrDefault(id, Quantity.ZERO) - automated }
        val missing = covered?.takeIf { order.waits }?.let { order.remaining(it, adjusted) }.orEmpty().associateBy { it.materialId }
        val short = order.shortages.map { it.materialId }.toSet()
        val materials = order.materials.map { material ->
            val id = material.materialId
            val reserved = covered?.takeIf { id in short }?.let { it[id] ?: Quantity.ZERO }
            MaterialProgress(
                id,
                material.name,
                material.unitCode,
                reserved?.let { minOf(it, material.required) } ?: material.required,
                consumed.getOrDefault(id, Quantity.ZERO),
                left[id] ?: Quantity.ZERO,
                auto.getValue(id).takeIf { MaterialUse.isAutomatic(order, material) },
                adjusted.getValue(id),
                missing[id]?.quantity,
            )
        }
        return Execution(
            order.id, order.number, order.productName, order.quantity, order.version, pieces, materials, reports,
            productId = order.productId, subproduct = order.producesSubproduct,
        )
    }

    /**
     * Valida um apontamento contra o saldo atual. Devolve falso quando a mesma chave já registrou os mesmos dados: o consumo
     * real, em qualquer ordem da lista, com o previsto refeito sobre os apontamentos anteriores a ela (a versão anterior manda o
     * ajuste). O chamador mantém o bloqueio da OS até gravar o apontamento e o consumo.
     */
    fun accepts(order: ProductionOrder, before: Execution, request: UUID, command: StageCommand): Boolean {
        val listed = command.consumption.map { it.materialId } + listOfNotNull(command.adjustment?.materialId)
        ensureNoConflict(listed.size == listed.toSet().size) { "Material repetido no apontamento" }
        if (listed.any { id -> order.materials.none { it.materialId == id } }) conflict("Material ausente na ficha da OS")
        val replayed = before.reports.indexOfFirst { it.requestId == request }
        if (replayed >= 0) {
            ensureNoConflict(sameReport(order, before.reports.drop(replayed + 1), before.reports[replayed], command)) {
                "Chave de apontamento reutilizada com outros dados"
            }
            return false
        }
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val step = ensureNotNull(balances(order, before.reports).getOrNull(command.pieceIndex)?.getOrNull(command.stepIndex)) {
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
     * o previsto de cada apontamento conta os anteriores, e a placa do corte, que sai por corte inteiro, pode ter sido paga só
     * pelo mais antigo (revisão final da Economia, I1).
     */
    fun acceptsReversal(
        order: ProductionOrder,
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
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val target = reports.find { it.requestId == report } ?: notFound("Apontamento ausente nesta OS")
        ensureNoConflict(!target.reversed) { "Apontamento já estornado" }
        val after = reports.map { if (it.requestId == report) it.copy(reversed = true) else it }
        val covered = balances(order, after).flatten().all { it.available >= 0 && it.excessAvailable >= 0 }
        ensureNoConflict(covered && unchecked(finished(order, after) + readyExcess(order, after)) >= 0) {
            "As peças deste apontamento já seguiram no roteiro"
        }
        val newer = reports.takeWhile { it.requestId != report }
        ensureNoConflict(newer.none { !it.reversed && it.pieceIndex == target.pieceIndex && it.stepIndex == target.stepIndex }) {
            "Estorne antes os apontamentos mais recentes desta etapa"
        }
        val kits = finished(order, after) to finished(order, reports)
        if (kits.first < kits.second) undoesKits(order, target, newer, kits)
        return true
    }

    /**
     * O estorno que derruba [kits] terminados (depois e antes) só vale para quem os terminou, porque a caixa (item direto) saiu
     * com ele: com apontamento vivo mais novo numa última etapa, foi esse que terminou; com peças prontas do estoque, a recepção
     * paga a caixa dos kits que completa, e o [target] só desfaz os kits cuja caixa levou. Senão o novo apontamento a levaria de
     * novo.
     */
    private fun undoesKits(order: ProductionOrder, target: StageReport, newer: List<StageReport>, kits: Pair<Long, Long>) {
        fun last(report: StageReport) =
            report.stepIndex == (order.pieces.getOrNull(report.pieceIndex)?.steps ?: order.productSteps).lastIndex
        // O apontamento só de excedente não termina kit: não segura o estorno.
        ensureNoConflict(newer.none { !it.reversed && it.quantity > 0 && last(it) }) {
            "Estorne antes o apontamento mais recente que terminou kits"
        }
        if (order.pieces.indices.none { StockParts.ready(order, it) > 0 }) return
        val paid = target.consumption.associate { it.materialId to it.quantity.value }
        val undone = MaterialUse.direct(order, kits.first, kits.second)
        ensureNoConflict(undone.all { (material, boxes) -> (paid[material] ?: BigDecimal.ZERO) >= boxes }) {
            "As peças prontas do estoque já completaram kits com este apontamento"
        }
    }

    /**
     * O apontamento gravado [recorded] tem as mesmas peças, o mesmo excedente e o mesmo consumo real do [command]; [earlier] veio
     * antes dele.
     */
    private fun sameReport(order: ProductionOrder, earlier: List<StageReport>, recorded: StageReport, command: StageCommand): Boolean {
        val same = with(recorded) {
            StageCommand(pieceIndex, stepIndex, quantity, lost = lost, excess = excess, excessLost = excessLost, excessTo = excessTo)
        }
        if (same != command.copy(consumption = emptyList(), adjustment = null)) return false
        val actual = ReportMaterials.of(order, earlier, command).map { Consumption(it.materialId, it.actual) }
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
