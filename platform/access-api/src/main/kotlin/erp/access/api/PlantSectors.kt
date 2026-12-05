package erp.access.api

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import java.util.UUID

/** Setor cadastrado na fábrica; [productionStep] falso marca setor que não é etapa do roteiro (administrativo, comercial). */
data class PlantSector(val id: String, val name: String, val productionStep: Boolean = true)

/** Setores da fábrica, usados para situar as etapas livres dos roteiros. */
fun interface PlantSectors {
    fun sectors(plant: PlantId): List<PlantSector>
}

/** Prévia feita pelo administrador com a concessão real de outra pessoa; a identidade de quem consulta nunca é trocada. */
interface PersonScopes {
    /** Exige que a conta administre a fábrica; a negativa é auditada e vira 403. */
    fun requireAdministrator(actor: Actor, plant: PlantId)

    /** Escopo da ação para a pessoa [person]. Pessoa fora da fábrica vira 404. */
    fun scopeOf(plant: PlantId, person: UUID, action: Permission): RecordScope
}
