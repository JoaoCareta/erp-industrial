package erp.productivity.domain

import erp.shared.kernel.BusinessDate
import erp.shared.kernel.Limits
import erp.shared.kernel.Text
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import java.time.LocalDate
import java.util.UUID

/** Manutenção feita numa máquina: uma preventiva dela ou, sem [preventiveId], um conserto. Só se desfaz por estorno. */
data class Maintenance(
    val id: UUID,
    val machineId: UUID,
    val preventiveId: UUID?,
    val day: LocalDate,
    val stoppedMinutes: Int,
    val note: String,
) {
    data class Request(val machineId: UUID, val preventiveId: UUID?, val day: LocalDate, val stoppedMinutes: Int, val note: String)

    /** A repetição da chave só vale para o mesmo registro. */
    fun requireSameAs(recorded: Maintenance) = ensureNoConflict(this == recorded) { "Chave já utilizada para outra manutenção" }

    /** A [preventive] escolhida ainda é uma das que a máquina tem; o conserto não escolhe nenhuma. */
    fun requirePreventive(preventive: Preventive?) = ensureNoConflict(preventiveId == null || preventive?.machineId == machineId) {
        "Esta máquina não tem esta preventiva. Atualize a tela e escolha outra"
    }

    companion object {
        private const val DAY_MINUTES = 1440

        fun of(id: UUID, request: Request, today: LocalDate): Maintenance {
            ensure(request.stoppedMinutes in 0..DAY_MINUTES) { "O tempo parada vai de 0 a 1.440 minutos" }
            val note = Text.of(request.note, Limits.NOTE) { "Conte o que foi feito, com até ${Limits.NOTE} caracteres" }
            val day = BusinessDate.of(request.day, today)
            return Maintenance(id, request.machineId, request.preventiveId, day, request.stoppedMinutes, note)
        }
    }
}

/** Uma manutenção gravada, com o setor que a máquina tinha, de onde saiu o tempo parada. */
data class RecordedMaintenance(val maintenance: Maintenance, val sectorId: String, val machine: String, val reversed: Boolean) {
    /** O motivo que o histórico de acessos mostra no estorno. */
    fun reversalReason() = "Manutenção de ${maintenance.day}, ${maintenance.stoppedMinutes} min parada"
}

/** Linha do histórico: sem [service] é um conserto. [canReverse] diz se quem consulta ainda pode estorná-la. */
data class MaintenanceEntry(
    val id: UUID,
    val day: LocalDate,
    val machine: String,
    val sectorId: String,
    val service: String?,
    val stoppedMinutes: Int,
    val note: String,
    val reversed: Boolean,
    val canReverse: Boolean = false,
    /** Quem registrou, só para quem vê a produtividade por funcionário no setor da linha. */
    val actorName: String? = null,
) {
    /** A linha para quem registra manutenção nos setores de [maintains]: a estornada não se estorna de novo. */
    fun maintainedIn(maintains: (String) -> Boolean) = copy(canReverse = !reversed && maintains(sectorId))
}
