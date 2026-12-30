package erp.production.domain

import erp.shared.kernel.Keyed
import erp.shared.kernel.Quantity
import java.time.Instant
import java.util.UUID

data class Consumption(val materialId: UUID, val quantity: Quantity)

/** Para onde vai o excedente concluído numa etapa: segue no roteiro para a próxima ou entra no estoque de peças daquela etapa. */
enum class ExcessDestination(override val key: String) : Keyed {
    NEXT("next"),
    STOCK("stock"),
    ;

    override fun toString() = key
}

/**
 * Apontamento de etapa; [consumption] é o consumo real de cada material que ele baixou do estoque. [excess] e [excessLost] são
 * as peças além do lote, concluídas e perdidas, e [excessTo] o destino do excedente concluído (nulo na última etapa: estoque).
 * [planned] é o que a baixa automática levava de cada material quando ele foi apontado; fica fora da resposta.
 */
data class StageReport(
    val requestId: UUID,
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val consumption: List<Consumption>,
    val actor: String?,
    val occurredAt: Instant,
    val lost: Int = 0,
    val reversed: Boolean = false,
    val excess: Int = 0,
    val excessLost: Int = 0,
    val excessTo: ExcessDestination? = null,
    /** O início medido (nulo quando o tempo foi informado), os minutos trabalhados (os da correção, quando há) e a origem deles. */
    val startedAt: Instant? = null,
    val workedMinutes: Long? = null,
    val workedTyped: Boolean = false,
    val workedFixed: Boolean = false,
    val planned: List<Consumption> = emptyList(),
)
