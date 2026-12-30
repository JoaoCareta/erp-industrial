package erp.productivity.application

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/* Fatos da Produtividade que só o Painel ouve, como qualquer `PlantEvent`: nenhum outro contexto os importa (ADR 0025). */

/** Uma máquina ou uma preventiva dela foi cadastrada, alterada ou excluída. */
data class MachineChanged(override val plant: PlantId, val machineId: UUID) : PlantEvent

/** Uma manutenção foi registrada numa máquina. */
data class MaintenanceRecorded(override val plant: PlantId, val maintenanceId: UUID, val machineId: UUID) : PlantEvent

/** Uma manutenção foi estornada: o tempo parada volta ao setor e a preventiva, à data anterior. */
data class MaintenanceReversed(override val plant: PlantId, val maintenanceId: UUID, val machineId: UUID) : PlantEvent
