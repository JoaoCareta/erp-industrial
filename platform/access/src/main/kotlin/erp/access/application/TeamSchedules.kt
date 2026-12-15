package erp.access.application

import erp.access.api.PlantDirectory
import erp.access.api.PlantSectors
import erp.access.api.SectorHours
import erp.access.domain.AdminTeam
import erp.access.domain.TeamInput
import erp.access.domain.scheduleToSave
import erp.access.domain.sectorMinutes
import erp.access.domain.validateSchedule
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** O horário de trabalho das equipes: gravado com a ficha, na transação e na revisão dela, e lido por setor e dia. */
@Component
class TeamSchedules(
    private val schedules: TeamScheduleRepository,
    private val directory: PlantDirectory,
    private val sectors: PlantSectors,
) : SectorHours {
    fun validate(plant: PlantId, input: TeamInput) = input.validateSchedule(directory.today(plant))

    fun save(plant: PlantId, team: UUID, input: TeamInput, existing: AdminTeam?) {
        input.scheduleToSave(existing, directory.today(plant))?.let { schedules.replace(plant, team, input.sectorId, it) }
    }

    /** A equipe excluída para de contar horas hoje; as dos dias anteriores ficam. */
    fun end(plant: PlantId, team: AdminTeam) {
        team.schedule?.let { schedules.replace(plant, team.id, team.sectorId, it.endedOn(directory.today(plant))) }
    }

    override fun minutes(plant: PlantId, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>> {
        val known = sectors.sectors(plant).map { it.id }.toSet()
        return sectorMinutes(schedules.startedUntil(plant, until), from, until).filterKeys { it in known }
    }
}
