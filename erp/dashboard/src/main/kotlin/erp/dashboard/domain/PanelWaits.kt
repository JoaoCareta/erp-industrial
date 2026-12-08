package erp.dashboard.domain

import erp.shared.kernel.Actor
import erp.shared.kernel.ensureNoConflict
import java.util.UUID

/**
 * Esperas longas do painel ao vivo numa fábrica, por [L] (a espera aberta pela tela). Quem já tem a revisão vigente espera
 * a próxima; quem está atrás recebe a vigente na hora. Cada pessoa mantém no máximo [MAX_PER_PERSON] esperas e a fábrica
 * [MAX_PER_PLANT]; a excedente é recusada, e a tela segue com a releitura de 30 s (plano da auditoria, P2.3; decisão B12).
 */
class PanelWaits<L : Any>(current: UUID) {
    var current = current
        private set
    private val waiting = mutableMapOf<L, Actor>()

    /** A revisão a entregar já, ou nula quando [listener] passa a esperar a próxima. */
    fun join(listener: L, after: UUID?, actor: Actor): UUID? {
        if (after != current) return current
        ensureNoConflict(waiting.size < MAX_PER_PLANT && waiting.values.count { it == actor } < MAX_PER_PERSON) {
            "Painel aberto em telas demais; feche uma delas"
        }
        waiting[listener] = actor
        return null
    }

    /** A espera terminou (resposta, tempo esgotado ou erro). */
    fun leave(listener: L) {
        waiting.remove(listener)
    }

    /** Passa à revisão [next] e devolve as esperas que ela atende. */
    fun advance(next: UUID): List<L> {
        current = next
        return waiting.keys.toList().also { waiting.clear() }
    }

    companion object {
        const val MAX_PER_PERSON = 10
        const val MAX_PER_PLANT = 200
    }
}
