package erp.access.api

import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import java.time.LocalDate
import java.util.UUID

/**
 * Setor cadastrado na fábrica; [productionStep] falso marca setor que não é etapa do roteiro (administrativo, comercial).
 * [cutting] marca o setor de corte a laser, cuja etapa leva o cálculo do corte; [parameters] são os campos que o cartão da
 * etapa desse setor mostra na ficha.
 */
data class PlantSector(
    val id: String,
    val name: String,
    val productionStep: Boolean = true,
    val cutting: Boolean = false,
    val parameters: List<SectorParameter> = emptyList(),
)

/** Setores da fábrica, usados para situar as etapas livres dos roteiros. */
fun interface PlantSectors {
    fun sectors(plant: PlantId): List<PlantSector>
}

/**
 * Minutos de trabalho de cada setor em cada dia do período, pelo horário das equipes que valia no dia (Permissões › Equipes). O
 * dia de folga vai com zero; o setor sem horário no período, ou que a fábrica já não tem, fica fora do mapa.
 */
fun interface SectorHours {
    fun minutes(plant: PlantId, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>>
}

/** Prévia feita pelo administrador com a concessão real de outra pessoa; a identidade de quem consulta nunca é trocada. */
interface PersonScopes {
    /** Exige que a conta administre a fábrica; a negativa é auditada e vira 403. */
    fun requireAdministrator(actor: Actor, plant: PlantId)

    /** Escopo da ação para a pessoa [person]. Pessoa fora da fábrica vira 404. */
    fun scopeOf(plant: PlantId, person: UUID, action: Permission): RecordScope
}
