package erp.productivity.application

import erp.productivity.domain.Machine
import erp.productivity.domain.Maintenance
import erp.productivity.domain.MaintenanceEntry
import erp.productivity.domain.Preventive
import erp.productivity.domain.RecordedMaintenance
import erp.productivity.domain.Stop
import erp.shared.kernel.Actor
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import java.time.LocalDate
import java.util.UUID

/** As máquinas em uso e as preventivas delas; a excluída só volta no histórico das manutenções. */
interface MachineRepository {
    fun machines(plant: PlantId): List<Machine>

    fun preventives(plant: PlantId): List<Preventive>

    /** A chave é de uma máquina ou preventiva da fábrica, em uso ou excluída. */
    fun taken(plant: PlantId, id: UUID): Boolean

    /** Inclui ou altera. */
    fun save(plant: PlantId, machine: Machine)

    fun save(plant: PlantId, preventive: Preventive)

    /** Tira a máquina das listas, com as preventivas dela. */
    fun removeMachine(plant: PlantId, id: UUID)

    fun removePreventive(plant: PlantId, id: UUID)
}

interface MaintenanceRepository {
    fun find(plant: PlantId, id: UUID): RecordedMaintenance?

    /** As do período, da mais recente para a mais antiga; com [sectors], só as feitas quando a máquina era de um deles. */
    fun page(plant: PlantId, range: WorkRange, sectors: Set<String>?, cursor: String?): Page<MaintenanceEntry>

    /** O dia da última manutenção não estornada de cada preventiva. */
    fun lastDone(plant: PlantId): Map<UUID, LocalDate>

    /** O tempo parada das não estornadas do período, por setor e dia. */
    fun stops(plant: PlantId, range: WorkRange): List<Stop>

    fun insert(plant: PlantId, maintenance: Maintenance, sectorId: String, actor: Actor)

    fun reverse(plant: PlantId, id: UUID, actor: Actor)
}
