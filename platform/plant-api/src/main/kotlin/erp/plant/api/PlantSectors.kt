package erp.plant.api

import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import java.time.LocalDate
import java.time.LocalTime

/**
 * Setor cadastrado na fábrica; [productionStep] falso marca setor que não é etapa do roteiro (administrativo, comercial);
 * [parameters] são os campos que o cartão da etapa desse setor mostra na ficha; [revision] avança a cada alteração (ADR 0043).
 */
data class PlantSector(
    val id: String,
    val name: String,
    val productionStep: Boolean = true,
    val parameters: List<SectorParameter> = emptyList(),
    val revision: Int = 1,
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

/** Um trecho de trabalho num dia, na hora da fábrica. */
data class WorkWindow(val start: LocalTime, val end: LocalTime)

/**
 * Os trechos das equipes do setor em cada dia, pelo horário que valia no dia. O dia de folga (ou com horário em vigor mas sem
 * trecho) vai com lista vazia; o dia sem horário em vigor, ou ausente, também é folga. Setor sem horário em dia nenhum do
 * período: mapa vazio.
 */
fun interface SectorShifts {
    fun windows(plant: PlantId, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>>
}
