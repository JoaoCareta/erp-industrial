package erp.access.application

import erp.access.api.PlantDirectory
import erp.access.api.PlantSectors
import erp.access.api.SectorHours
import erp.access.api.SectorShifts
import erp.access.api.WorkWindow
import erp.access.domain.AdminTeam
import erp.access.domain.SectorSchedule
import erp.access.domain.TeamInput
import erp.access.domain.scheduleToSave
import erp.access.domain.sectorMinutes
import erp.access.domain.sectorWindows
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
) : SectorHours,
    SectorShifts {
    fun validate(plant: PlantId, input: TeamInput) = input.validateSchedule(directory.today(plant))

    fun save(plant: PlantId, team: UUID, input: TeamInput, existing: AdminTeam?) {
        val today = directory.today(plant)
        val next = SectorSchedule(team, input.sectorId, input.scheduleToSave(existing, today) ?: return)
        val stays = existing?.sectorId == input.sectorId
        schedules.replace(plant, if (stays) next.keepingSectorsOf(schedules.startedUntil(plant, today)) else listOf(next))
    }

    /** A equipe excluída para de contar horas hoje; as dos dias anteriores ficam. */
    fun end(plant: PlantId, team: AdminTeam) {
        team.schedule?.let { schedules.replace(plant, listOf(SectorSchedule(team.id, team.sectorId, it.endedOn(directory.today(plant))))) }
    }

    override fun minutes(plant: PlantId, from: LocalDate, until: LocalDate): Map<String, Map<LocalDate, Long>> {
        val known = sectors.sectors(plant).map { it.id }.toSet()
        return sectorMinutes(schedules.startedUntil(plant, until), from, until).filterKeys { it in known }
    }

    override fun windows(plant: PlantId, sectorId: String, from: LocalDate, until: LocalDate): Map<LocalDate, List<WorkWindow>> =
        if (sectors.sectors(plant).none { it.id == sectorId }) {
            emptyMap()
        } else {
            sectorWindows(schedules.startedUntil(plant, until), sectorId, from, until)
        }
}
