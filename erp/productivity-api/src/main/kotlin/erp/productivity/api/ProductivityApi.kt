package erp.productivity.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.LocalDate
import java.util.UUID

/* Linguagem publicada da Produtividade: o que ela pede à Produção e à Engenharia (ADR 0021). */

/** Versão da ficha do produto ou do subproduto que uma OS seguiu. */
data class OrderSheet(val product: UUID, val version: Int)

/**
 * Etapa do roteiro de uma versão, pelos índices do apontamento: o da peça (o número de peças é o roteiro do produto inteiro) e o
 * da etapa dela.
 */
data class StageKey(val sheet: OrderSheet, val pieceIndex: Int, val stepIndex: Int)

/**
 * O que foi apontado numa etapa: as boas ([good], com o excedente) e as perdidas, em peças ou, no roteiro do produto, em kits.
 * [sectorId] é nulo na etapa antiga ou de setor que a fábrica já não tem.
 */
data class StageDone(val stage: StageKey, val sectorId: String?, val good: Long, val lost: Long)

/** Implementado pela Produção: os apontamentos não estornados de um período, nos dias da fábrica. */
interface StageOutput {
    fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone>

    /** Os dias em que alguém apontou alguma etapa na fábrica. */
    fun activeDays(plant: PlantId, from: LocalDate, until: LocalDate): Set<LocalDate>
}

/**
 * Implementado pela Engenharia: os minutos de uma peça, ou de um kit no roteiro do produto, em cada etapa das versões pedidas,
 * também das excluídas (ADR 0020). A etapa sem tempo na ficha vem com zero; a versão que o grupo não tem fica fora do mapa.
 */
fun interface StageTimes {
    fun minutes(group: GroupId, sheets: Set<OrderSheet>): Map<StageKey, Quantity>
}

/** Uma máquina ou uma preventiva dela foi cadastrada, alterada ou excluída. */
data class MachineChanged(override val plant: PlantId, val machineId: UUID) : PlantEvent

/** Uma manutenção foi registrada numa máquina. */
data class MaintenanceRecorded(override val plant: PlantId, val maintenanceId: UUID, val machineId: UUID) : PlantEvent

/** Uma manutenção foi estornada: o tempo parada volta ao setor e a preventiva, à data anterior. */
data class MaintenanceReversed(override val plant: PlantId, val maintenanceId: UUID, val machineId: UUID) : PlantEvent
