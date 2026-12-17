package erp.production.domain

import erp.production.api.Consumption
import erp.production.api.ExcessDestination

/**
 * Apontamento de etapa: peças concluídas seguem para a próxima etapa; peças perdidas saem do roteiro. [consumption] é o consumo
 * real de cada material; [adjustment], o objeto único da versão anterior, o ajuste com sinal sobre o previsto de um material.
 * [excess], [excessLost] e [excessTo] são o excedente ([ExcessRules]), além do lote. [typedMinutes] é o tempo que a pessoa
 * informa quando não iniciou a etapa; com início, o relógio vale e ele é ignorado ([WorkedTime.close]).
 */
data class StageCommand(
    val pieceIndex: Int,
    val stepIndex: Int,
    val quantity: Int,
    val consumption: List<Consumption> = emptyList(),
    val lost: Int = 0,
    val adjustment: Consumption? = null,
    val excess: Int = 0,
    val excessLost: Int = 0,
    val excessTo: ExcessDestination? = null,
    val typedMinutes: Int? = null,
)
