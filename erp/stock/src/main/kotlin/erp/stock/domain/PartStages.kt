package erp.stock.domain

import erp.shared.kernel.Limits
import erp.shared.kernel.UnitCost
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** Peça numa etapa do roteiro; [stage] nulo é a pronta. */
data class PartStage(val partId: UUID, val stage: String?)

/** Custo médio móvel de uma peça·etapa (ADR 0017). */
object PartCost {
    /**
     * Médio depois de um movimento de [physical] peças sobre [quantity] peças ao [average]. Entrada valorada ([unitCost])
     * recalcula; entrada sem valor entra pelo médio; saída mantém; o estorno ([reversing]) tira ou devolve pelo valor da
     * origem. Sem médio anterior, a entrada valorada vale o seu custo. Quantidade zerada fica nula; nunca abaixo de zero (teto
     * conhecido: a saída leva o médio, não o custo da entrada, e o estorno posterior de uma entrada cara pode zerar o médio).
     */
    fun after(quantity: Long, average: UnitCost?, physical: Int, unitCost: UnitCost?, reversing: PartEvent?): UnitCost? {
        val total = quantity + physical
        if (total <= 0) return null
        val cost = (if (reversing != null) reversing.unitCost else unitCost.takeIf { physical > 0 }) ?: return average
        val base = average ?: return cost.takeIf { physical > 0 }
        val value = base.amount * quantity.toBigDecimal() + cost.amount * physical.toBigDecimal()
        return UnitCost.of(value.divide(total.toBigDecimal(), Limits.UNIT_COST_SCALE, RoundingMode.HALF_UP).max(BigDecimal.ZERO))
    }
}

/** Regras do saldo de peças por etapa. */
object PartStages {
    /**
     * Quanto da peça·etapa pode ir para uma OS: na pronta, só o que os movimentos trouxeram e ainda não foi reservado
     * automaticamente ([moved]), dentro do livre; as peças que outra OS concluiu no lote nunca são tomadas (Decisão 4).
     */
    fun offerable(stage: String?, free: Long, moved: Long): Long = if (stage == null) minOf(free, moved) else free
}
