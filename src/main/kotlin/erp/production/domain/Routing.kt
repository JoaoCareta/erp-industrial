package erp.production.domain

import erp.production.api.Consumption
import erp.production.api.Execution
import erp.production.api.MaterialProgress
import erp.production.api.PieceProgress
import erp.production.api.StageCard
import erp.production.api.StageProgress
import erp.production.api.StageReport
import erp.production.api.StageTotal
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.plain
import java.math.BigDecimal
import java.util.UUID

data class StageCommand(val pieceIndex: Int, val stepIndex: Int, val quantity: Int, val consumption: Consumption?)

/**
 * Saldo de cada etapa do roteiro. A etapa pode receber o volume concluído na anterior, descontadas as peças já apontadas nela;
 * a primeira etapa recebe o lote inteiro.
 */
object RoutingProgress {
    fun of(order: ProductionOrder, reports: List<StageReport>): Execution {
        ensureNoConflict(order.releasedAt != null) { "Libere a OS antes de iniciar o roteiro" }
        val completed = reports.groupBy { it.pieceIndex to it.stepIndex }.mapValues { (_, work) -> work.sumOf { it.quantity.toLong() } }
        val pieces = order.pieces.mapIndexed { pieceIndex, piece ->
            val total = order.quantity.toLong() * piece.perKit
            var received = total
            val steps = piece.steps.mapIndexed { stepIndex, name ->
                val done = completed.getOrDefault(pieceIndex to stepIndex, 0L)
                val available = received - done
                received = done
                StageProgress(stepIndex, name, available.toString(), done.toString())
            }
            PieceProgress(pieceIndex, piece.name, total.toString(), steps)
        }
        val consumed = reports.mapNotNull { it.consumption }.groupBy { it.materialId }
            .mapValues { (_, uses) -> uses.sumOf { it.quantity.toBigDecimal() } }
        val materials = order.materials.map { material ->
            val used = consumed.getOrDefault(material.materialId, BigDecimal.ZERO)
            val remaining = if (order.closedAt == null) (material.required.toBigDecimal() - used).plain() else "0"
            MaterialProgress(material.materialId, material.name, material.unitCode, material.required, used.plain(), remaining)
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
            ensureNoConflict(StageCommand(replay.pieceIndex, replay.stepIndex, replay.quantity, replay.consumption) == command) {
                "Chave de apontamento reutilizada com outros dados"
            }
            return false
        }
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val step = ensureNotNull(before.pieces.getOrNull(command.pieceIndex)?.steps?.getOrNull(command.stepIndex)) {
            "Etapa ausente no roteiro da peça"
        }
        ensureNoConflict(command.quantity.toLong() <= step.available.toLong()) { "Quantidade acima do saldo disponível nesta etapa" }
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
                fun card(index: Int?, quantity: String) =
                    StageCard(order.orderId, order.number, piece.pieceIndex, piece.name, index, quantity)
                for (step in piece.steps) {
                    val cards = stages.getOrPut(step.name) { mutableListOf() }
                    if (step.available != "0") cards.add(card(step.stepIndex, step.available))
                }
                val completed = piece.steps.last().completed
                if (completed != "0") finished.add(card(null, completed))
            }
        }
        val totals = stages.map { StageTotal(it.key, it.value) }
        return if (totals.isEmpty()) totals else totals + StageTotal(null, finished)
    }
}
