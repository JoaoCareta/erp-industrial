package erp.production.domain

import erp.shared.kernel.Quantity
import erp.shared.kernel.Shown
import erp.shared.kernel.StepParameter
import java.time.Instant
import java.util.UUID

/** Campo rotulado de um cartão do Kanban ou da prévia do administrador. */
data class PreviewField(val label: Shown.Label, val value: Shown)

/** O que a baixa automática leva de um material se o disponível inteiro da etapa for apontado (Economia, apontamento no Kanban). */
data class PlannedMaterial(val materialId: UUID, val name: String, val unitCode: String, val quantity: Quantity)

data class StageProgress(
    val stepIndex: Int,
    val name: String,
    val available: Quantity,
    val completed: Quantity,
    val fields: List<PreviewField> = emptyList(),
    val canReport: Boolean? = null,
    /** Falso na etapa visível cujo apontamento a pessoa não estorna (Estornar apontamento fora do setor dela). */
    val canReverse: Boolean? = null,
    val lost: Quantity = Quantity.ZERO,
    val sectorId: String? = null,
    val parameters: List<StepParameter> = emptyList(),
    val planned: List<PlannedMaterial> = emptyList(),
    /** O excedente disponível na etapa, fora do lote ([available]); nunca vira kit. */
    val excess: Quantity = Quantity.ZERO,
    /** As peças do estoque que a OS recebeu nesta etapa; já estão em [available]. */
    val fromStock: Quantity = Quantity.ZERO,
    /** As peças do lote que o estoque já entregou adiante desta etapa: não passam por ela e já saíram de [available]. */
    val coveredByStock: Quantity = Quantity.ZERO,
    /** As peças do lote que estão com terceiros nesta etapa; já saíram de [available]. */
    val withPartner: Quantity = Quantity.ZERO,
    /** Os inícios abertos na etapa, do mais antigo: o cartão diz "Em andamento desde" o primeiro. */
    val starts: List<StageStartView> = emptyList(),
)

/** Um início aberto como a tela o vê: [person] só com `board.data.people`; [id] só no da própria conta, que o cancela. */
data class StageStartView(val since: Instant, val mine: Boolean, val id: UUID?, val person: String?)

/**
 * Trecho do roteiro na execução; [product] marca o roteiro do produto, que vem por último, com `pieceIndex` igual ao número
 * de peças da OS inteira, também na visão setorial.
 */
data class PieceProgress(
    val pieceIndex: Int,
    val name: String,
    val total: Quantity,
    val steps: List<StageProgress>,
    val includesLastStep: Boolean? = null,
    val product: Boolean = false,
)

/**
 * O material da OS na execução: [consumed] é a baixa [automatic] dos apontamentos mais os ajustes do operador
 * ([adjusted], a perda positiva e a sobra negativa; na OS antiga, o consumo informado), em separado.
 */
data class MaterialProgress(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val initial: Quantity,
    val consumed: Quantity,
    val remaining: Quantity,
    /** Ausente na OS antiga, sem baixa automática: ali o ajuste é o consumo informado e não há sobra a descontar. */
    val automatic: Quantity? = null,
    val adjusted: Quantity = consumed,
    /** A falta que resta do material na OS liberada com falta, enquanto ela espera; ausente nas outras. */
    val shortage: Quantity? = null,
    /** O que saiu na chegada das peças ([StockParts.directDebit]), na OS encerrada; ausente quando nada saiu assim. */
    val arrival: Quantity? = null,
)

data class Execution(
    val orderId: UUID,
    val number: Long,
    val productName: String,
    val quantity: Int,
    val version: Int,
    val pieces: List<PieceProgress>,
    val materials: List<MaterialProgress>,
    val reports: List<StageReport>,
    val partial: Boolean = false,
    val productId: UUID,
    /** OS de produto intermediário: no meio do roteiro o excedente só segue; pronto, entra pela conferência. */
    val intermediateProduct: Boolean = false,
) {
    /** O que o Estoque baixou de cada material ([debited]) além do consumo dos apontamentos saiu na chegada das peças. */
    fun withArrivals(debited: Map<UUID, Quantity>): Execution = copy(
        materials = materials.map { material ->
            val arrival = debited[material.materialId]?.minus(material.consumed)
            material.copy(arrival = arrival?.takeIf { it > Quantity.ZERO })
        },
    )
}
