package erp.production.application

import erp.access.api.PlantAccess
import erp.production.domain.StageStart
import erp.shared.kernel.PlantId
import java.time.LocalDateTime
import java.util.UUID

interface StageStarts {
    /** Os inícios abertos de cada uma das [orders] (OS → inícios), em lotes de `IN_CHUNK`. */
    fun open(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<StageStart>>

    /** Marca o início de [access] na etapa; falso, sem gravar, quando a chave [id] já existe ou a pessoa já tem início aberto nela. */
    fun insert(access: PlantAccess, order: UUID, id: UUID, pieceIndex: Int, stepIndex: Int, at: LocalDateTime): Boolean

    /** Tira o início [id]; falso quando ele não existe (já cancelado ou consumido). */
    fun remove(plant: PlantId, order: UUID, id: UUID): Boolean

    /** Tira todos os inícios abertos da OS [order], num `delete` só: a OS encerrada não guarda início. */
    fun removeAll(plant: PlantId, order: UUID)
}
