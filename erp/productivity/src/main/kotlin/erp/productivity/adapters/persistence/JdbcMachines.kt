package erp.productivity.adapters.persistence

import erp.productivity.application.MachineRepository
import erp.productivity.domain.Machine
import erp.productivity.domain.Preventive
import erp.shared.adapters.persistence.one
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcMachines(private val db: JdbcTemplate) : MachineRepository {
    override fun machines(plant: PlantId): List<Machine> = db.query(
        "select id,name,sector_id,revision from machine where plant_id=? and removed_at is null",
        { row, _ ->
            Machine(row.getObject("id", UUID::class.java), row.getString("name"), row.getString("sector_id"), row.getInt("revision"))
        },
        plant.value,
    )

    override fun preventives(plant: PlantId): List<Preventive> = db.query(
        """select p.id,p.machine_id,p.service,p.every_days,p.last_done,p.revision from machine_plan p
            join machine m on m.plant_id=p.plant_id and m.id=p.machine_id and m.removed_at is null
            where p.plant_id=? and p.removed_at is null""",
        { row, _ ->
            Preventive(
                row.getObject("id", UUID::class.java),
                row.getObject("machine_id", UUID::class.java),
                row.getString("service"),
                row.getInt("every_days"),
                row.getObject("last_done", LocalDate::class.java),
                row.getInt("revision"),
            )
        },
        plant.value,
    )

    override fun taken(plant: PlantId, id: UUID): Boolean = db.one(
        "select exists(select 1 from machine where plant_id=? and id=?) or exists(select 1 from machine_plan where plant_id=? and id=?)",
        Boolean::class.javaObjectType,
        plant.value,
        id,
        plant.value,
        id,
    )

    override fun save(plant: PlantId, machine: Machine) {
        db.update(
            """insert into machine(plant_id,id,name,sector_id,revision) values(?,?,?,?,?)
                on duplicate key update name=values(name),sector_id=values(sector_id),revision=values(revision)""",
            plant.value,
            machine.id,
            machine.name,
            machine.sectorId,
            machine.revision,
        )
    }

    override fun save(plant: PlantId, preventive: Preventive) {
        db.update(
            """insert into machine_plan(plant_id,id,machine_id,service,every_days,last_done,revision) values(?,?,?,?,?,?,?)
                on duplicate key update service=values(service),every_days=values(every_days),last_done=values(last_done),
                revision=values(revision)""",
            plant.value,
            preventive.id,
            preventive.machineId,
            preventive.service,
            preventive.everyDays,
            preventive.lastDone,
            preventive.revision,
        )
    }

    override fun removeMachine(plant: PlantId, id: UUID) {
        db.update("update machine set removed_at=utc_timestamp(6) where plant_id=? and id=?", plant.value, id)
    }

    override fun removePreventive(plant: PlantId, id: UUID) {
        db.update("update machine_plan set removed_at=utc_timestamp(6) where plant_id=? and id=?", plant.value, id)
    }
}
