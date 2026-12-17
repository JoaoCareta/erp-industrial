package erp.production.application

import erp.access.api.PlantAccess
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import java.time.LocalDateTime
import java.util.UUID

/** O início aberto de uma etapa: quem marcou, o nome dele e a hora ([since], UTC). Some ao apontar ou ao cancelar. */
data class StageStart(val id: UUID, val pieceIndex: Int, val stepIndex: Int, val actor: Actor, val name: String, val since: LocalDateTime)

interface StageStarts {
    /** Os inícios abertos de cada uma das [orders] (OS → inícios), em lotes de `IN_CHUNK`. */
    fun open(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageStart>>

    /** Marca o início de [access] na etapa; falso quando a pessoa já tem início aberto nela. */
    fun insert(access: PlantAccess, order: UUID, id: UUID, pieceIndex: Int, stepIndex: Int, at: LocalDateTime): Boolean

    /** Tira o início [id]; falso quando ele não existe (já cancelado ou consumido). */
    fun remove(plant: PlantId, order: UUID, id: UUID): Boolean
}
