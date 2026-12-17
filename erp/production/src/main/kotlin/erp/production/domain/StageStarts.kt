package erp.production.domain

import erp.production.api.Execution
import erp.production.api.StageStartView
import erp.shared.kernel.Actor
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.ensureNotNull
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** O início aberto de uma etapa: quem marcou, o nome dele e a hora ([since], UTC). Some ao apontar ou ao cancelar. */
data class StageStart(val id: UUID, val pieceIndex: Int, val stepIndex: Int, val actor: Actor, val name: String, val since: LocalDateTime)

/** Início da etapa no Kanban (início e fim da tarefa): cada pessoa tem no máximo um início aberto em cada etapa. */
object StageStartRules {
    /**
     * Valida o início [start] contra o andamento [progress] da [order] e os inícios [open] dela. Falso, sem recusar, na
     * repetição da chave ou quando a pessoa já tem início na etapa: vale o primeiro. A etapa aceita início quando aceitaria
     * apontamento: tem peças do lote ou excedente disponíveis, ou é a primeira etapa de uma peça, onde o excedente nasce
     * ([ExcessRules]).
     */
    fun acceptsStart(order: ProductionOrder, progress: Execution, open: List<StageStart>, start: StageStart): Boolean {
        if (open.any { it.id == start.id || it.actor == start.actor && it.sameStage(start) }) return false
        ensureNoConflict(order.closedAt == null) { "OS encerrada" }
        val piece = progress.pieces.find { it.pieceIndex == start.pieceIndex }
        val step = ensureNotNull(piece?.steps?.find { it.stepIndex == start.stepIndex }) { "Etapa ausente no roteiro da peça" }
        val excessBorn = piece?.product == false && start.stepIndex == 0
        ensureNoConflict(!step.available.isZero || !step.excess.isZero || excessBorn) { "Não há peças para iniciar nesta etapa" }
        return true
    }

    /** Só a própria conta cancela o seu início [id]; o de outra conta, ou o que já não está aberto, fica como está. */
    fun cancels(open: List<StageStart>, id: UUID, me: Actor): Boolean = open.any { it.id == id && it.actor == me }

    /** A execução com os inícios [starts] em cada etapa, do mais antigo; a chave vai só nos de [me]. */
    fun Execution.withStarts(starts: List<StageStart>, me: Actor): Execution {
        val byStage = starts.sortedBy { it.since }.groupBy({ it.pieceIndex to it.stepIndex }) { start ->
            val mine = start.actor == me
            StageStartView(start.since.toInstant(ZoneOffset.UTC), mine, start.id.takeIf { mine }, start.name)
        }
        return copy(
            pieces = pieces.map { piece ->
                piece.copy(steps = piece.steps.map { it.copy(starts = byStage[piece.pieceIndex to it.stepIndex].orEmpty()) })
            },
        )
    }

    private fun StageStart.sameStage(other: StageStart) = pieceIndex == other.pieceIndex && stepIndex == other.stepIndex
}
