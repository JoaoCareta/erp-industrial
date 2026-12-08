package erp.production.domain

import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.PieceProgress
import erp.production.api.StageCard
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageTotal
import erp.shared.kernel.Quantity
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import java.math.BigDecimal
import java.util.UUID

/** Apontamento de etapa: peças concluídas seguem para a próxima etapa; peças perdidas saem do roteiro. */
data class StageCommand(val pieceIndex: Int, val stepIndex: Int, val quantity: Int, val consumption: Consumption?, val lost: Int = 0)

/**
 * Saldo de cada etapa do roteiro. A etapa pode receber o volume concluído na anterior, descontadas as peças já apontadas nela;
 * a primeira etapa recebe o lote inteiro.
 */
object RoutingProgress {
    /** Saldo numérico de uma etapa; o contrato o leva como texto para não perder precisão no navegador. */
    private data class StepBalance(val available: Long, val done: Long, val lost: Long)

    /** Saldos de cada etapa de cada peça, pela ordem do roteiro. */
    private fun balances(order: ProductionOrder, reports: List<StageReport>): List<List<StepBalance>> {
        val byStep = reports.groupBy { it.pieceIndex to it.stepIndex }
        val completed = byStep.mapValues { (_, work) -> work.sumOf { it.quantity.toLong() } }
        val lost = byStep.mapValues { (_, work) -> work.sumOf { it.lost.toLong() } }
        return order.pieces.mapIndexed { pieceIndex, piece ->
            var received = order.quantity.toLong() * piece.perKit
            piece.steps.indices.map { stepIndex ->
                val done = completed.getOrDefault(pieceIndex to stepIndex, 0L)
                val discarded = lost.getOrDefault(pieceIndex to stepIndex, 0L)
                StepBalance(received - done - discarded, done, discarded).also { received = done }
            }
        }
    }

    /**
     * Unidades (kits, ou unidades do intermediário) que o roteiro já terminou: em cada peça, o concluído na última etapa
     * dividido pela quantidade por unidade; vale a peça mais atrasada. Sem nenhuma etapa no roteiro, o lote inteiro.
     */
    fun finished(order: ProductionOrder, reports: List<StageReport>): Long =
        order.pieces.zip(balances(order, reports)).filter { (piece, _) -> piece.steps.isNotEmpty() && piece.perKit > 0 }
            .minOfOrNull { (piece, steps) -> steps.last().done / piece.perKit } ?: order.quantity.toLong()

    fun of(order: ProductionOrder, reports: List<StageReport>): Execution {
        ensureNoConflict(order.releasedAt != null) { "Libere a OS antes de iniciar o roteiro" }
        val pieces = order.pieces.zip(balances(order, reports)).mapIndexed { pieceIndex, (piece, steps) ->
            val total = order.quantity.toLong() * piece.perKit
            PieceProgress(
                pieceIndex,
                piece.name,
                Quantity.of(total.toBigDecimal()),
                steps.mapIndexed { stepIndex, step ->
                    StageProgress(
                        stepIndex,
                        piece.steps[stepIndex],
                        Quantity.of(step.available.toBigDecimal()),
                        Quantity.of(step.done.toBigDecimal()),
                        lost = Quantity.of(step.lost.toBigDecimal()),
                    )
                },
            )
        }
        val informed = reports.mapNotNull { it.consumption }.groupBy { it.materialId }
            .mapValues { (_, uses) -> uses.fold(Quantity.ZERO) { sum, use -> sum + use.quantity } }
        val automatic = MaterialUse.automatic(order, reports)
        val automated = order.pieces.any { it.inputs.isNotEmpty() }
        val materials = order.materials.map { material ->
            val adjusted = informed.getOrDefault(material.materialId, Quantity.ZERO)
            val auto = Quantity.of(automatic[material.materialId] ?: BigDecimal.ZERO)
            val used = auto + adjusted
            // A perda que passou da reserva saiu do saldo livre (composição, 7.2): a reserva restante não fica negativa.
            val remaining = if (order.closedAt == null) maxOf(material.required - used, Quantity.ZERO) else Quantity.ZERO
            MaterialProgress(
                material.materialId,
                material.name,
                material.unitCode,
                material.required,
                used,
                remaining,
                auto.takeIf {
                    automated
                },
                adjusted,
            )
        }
        return Execution(
            order.id, order.number, order.productName, order.quantity, order.version, pieces, materials, reports,
            productId = order.productId,
        )
    }

    /**
     * Valida um apontamento contra o saldo atual. Devolve falso quando a mesma chave já registrou os mesmos dados.
     * O chamador mantém o bloqueio da OS até gravar o apontamento e o consumo.
     */
    fun accepts(order: ProductionOrder, before: Execution, request: UUID, command: StageCommand): Boolean {
        before.reports.find { it.requestId == request }?.let { replay ->
            val recorded = StageCommand(replay.pieceIndex, replay.stepIndex, replay.quantity, replay.consumption, replay.lost)
            ensureNoConflict(recorded == command) {
                "Chave de apontamento reutilizada com outros dados"
            }
            return false
        }
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val step = ensureNotNull(balances(order, before.reports).getOrNull(command.pieceIndex)?.getOrNull(command.stepIndex)) {
            "Etapa ausente no roteiro da peça"
        }
        ensure(command.quantity >= 0 && command.lost >= 0 && command.quantity + command.lost > 0) {
            "Informe as peças concluídas ou a perda"
        }
        ensureNoConflict(command.quantity.toLong() + command.lost <= step.available) {
            "Peças concluídas e perdidas acima do saldo disponível nesta etapa (${step.available})"
        }
        command.consumption?.let { used ->
            if (before.materials.none { it.materialId == used.materialId }) conflict("Material ausente na ficha da OS")
        }
        return true
    }

    /** Conserva cada saldo do Kanban. A coluna sem etapa reúne as peças que passaram pela última operação. */
    fun columns(board: List<Execution>): List<StageTotal> {
        val stages = linkedMapOf<String, MutableList<StageCard>>()
        val finished = mutableListOf<StageCard>()
        for (order in board) {
            for (piece in order.pieces) {
                fun card(index: Int?, quantity: Quantity) =
                    StageCard(order.orderId, order.number, piece.pieceIndex, piece.name, index, quantity)
                for (step in piece.steps) {
                    val cards = stages.getOrPut(step.name) { mutableListOf() }
                    if (!step.available.isZero) cards.add(card(step.stepIndex, step.available))
                }
                val completed = piece.steps.lastOrNull()?.completed ?: Quantity.ZERO
                if (!completed.isZero) finished.add(card(null, completed))
            }
        }
        val totals = stages.map { StageTotal(it.key, it.value) }
        return if (totals.isEmpty()) totals else totals + StageTotal(null, finished)
    }
}
