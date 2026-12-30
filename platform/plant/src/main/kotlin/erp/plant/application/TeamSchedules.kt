package erp.plant.application

import erp.plant.api.PlantSectors
import erp.plant.api.ScheduleRegistry
import erp.plant.api.SectorHours
import erp.plant.api.SectorSchedule
import erp.plant.api.SectorShifts
import erp.plant.api.TeamSchedule
import erp.plant.api.WorkWindow
import erp.plant.domain.endedOn
import erp.plant.domain.keepingSectorsOf
import erp.plant.domain.sectorMinutes
import erp.plant.domain.sectorWindows
import erp.plant.domain.validate
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** O horário de trabalho das equipes: gravado com a ficha, na transação e na revisão dela, e lido por setor e dia. */
@Component
class TeamSchedules(private val schedules: TeamScheduleRepository, private val sectors: PlantSectors) :
    ScheduleRegistry,
    SectorHours,
    SectorShifts {
    override fun validate(schedule: TeamSchedule?, today: LocalDate) {
        schedule?.validate(today)
    }

    override fun current(plant: PlantId, team: UUID?): Map<UUID, TeamSchedule> = schedules.current(plant, team)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun save(plant: PlantId, next: SectorSchedule, sameSector: Boolean, today: LocalDate) =
        schedules.replace(plant, if (sameSector) next.keepingSectorsOf(schedules.startedUntil(plant, today)) else listOf(next))

    @Transactional(propagation = Propagation.MANDATORY)
    override fun end(plant: PlantId, last: SectorSchedule, today: LocalDate) =
        schedules.replace(plant, listOf(last.copy(schedule = last.schedule.endedOn(today))))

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
