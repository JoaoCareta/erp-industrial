package erp.productivity.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.Page
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/* Linguagem publicada da Produtividade: o que ela pede à Produção e à Engenharia (ADR 0021). */

/** Versão da ficha do produto ou do produto intermediário que uma OS seguiu. */
data class OrderSheet(val product: UUID, val version: Int)

/**
 * Etapa do roteiro de uma versão, pelos índices do apontamento: o da peça (o número de peças é o roteiro do produto inteiro) e o
 * da etapa dela.
 */
data class StageKey(val sheet: OrderSheet, val pieceIndex: Int, val stepIndex: Int)

/** A conta que apontou (ADR 0024): [id] é o assunto do login, que não muda com o nome; [name], o nome mais recente dela no período. */
data class Reporter(val id: String, val name: String)

/**
 * Um apontamento no dia da fábrica: as boas ([good], com o excedente) e as perdidas, em peças ou, no roteiro do produto, em kits.
 * [sectorId] é nulo na etapa antiga ou de setor que a fábrica já não tem. [worked] são os minutos efetivos (a correção do
 * administrador vale), nulos no apontamento antigo; [typed] diz que o tempo foi informado em vez de medido.
 */
data class StageDone(
    val stage: StageKey,
    val sectorId: String?,
    val good: Long,
    val lost: Long,
    val person: Reporter,
    val day: LocalDate,
    val worked: Long? = null,
    val typed: Boolean = false,
)

/**
 * Um apontamento na lista de uma pessoa; no roteiro do produto, [piece] é o nome do produto. [sectorId], como em [StageDone].
 * [startedAt] é o início marcado (nulo se o tempo foi informado); [workedMinutes], os efetivos; [fixed], se o administrador corrigiu.
 */
data class PersonReport(
    val id: UUID,
    val occurredAt: Instant,
    val piece: String,
    val stage: String,
    val sectorId: String?,
    val good: Long,
    val lost: Long,
    val startedAt: Instant?,
    val workedMinutes: Long?,
    val typed: Boolean,
    val fixed: Boolean,
)

/** Implementado pela Produção: os apontamentos não estornados de um período, nos dias da fábrica. */
interface StageOutput {
    fun done(plant: PlantId, from: LocalDate, until: LocalDate): List<StageDone>

    /**
     * Os da conta [person] ([Reporter.id]) nas etapas dos setores que passam em [inSector], do mais recente ao mais antigo, pela
     * ordem em que foram gravados. Os de outro setor não ocupam a página nem deixam a seguinte.
     */
    fun reportsOf(
        plant: PlantId,
        person: String,
        from: LocalDate,
        until: LocalDate,
        cursor: String?,
        inSector: (String?) -> Boolean,
    ): Page<PersonReport>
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
