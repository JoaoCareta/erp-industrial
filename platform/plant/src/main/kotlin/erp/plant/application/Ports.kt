package erp.plant.application

import erp.plant.api.PlantSector
import erp.plant.api.Sector
import erp.plant.api.SectorSchedule
import erp.plant.api.TeamSchedule
import erp.shared.kernel.PlantId
import java.time.LocalDate
import java.util.UUID

/** O cadastro dos setores da fábrica. */
interface SectorRepository {
    /** Grava o setor com a chave do pedido que o criou, para o reenvio dele devolver o setor (ADR 0010). */
    fun createSector(plant: PlantId, sector: Sector, key: UUID?)

    /** A chave do pedido que criou o setor; nula no setor antigo ou criado sem chave. */
    fun sectorKey(plant: PlantId, id: String): UUID?

    /** Grava as marcas, os parâmetros e a revisão do setor. */
    fun updateSector(plant: PlantId, sector: PlantSector)

    fun removeSector(plant: PlantId, id: String)
}

/** Os horários de trabalho das equipes, com vigência; os da equipe excluída ficam. */
interface TeamScheduleRepository {
    /** O último horário gravado de cada equipe da fábrica, ou só da [team]. */
    fun current(plant: PlantId, team: UUID?): Map<UUID, TeamSchedule>

    /** Os horários de todas as equipes da fábrica que começaram até [until]. */
    fun startedUntil(plant: PlantId, until: LocalDate): List<SectorSchedule>

    /** Grava os horários de uma equipe, em ordem de data, no lugar dos que começavam no dia do primeiro ou depois. */
    fun replace(plant: PlantId, schedules: List<SectorSchedule>)
}
