package erp.stock.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.Text
import erp.shared.kernel.UnitCost
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.forbidden
import erp.shared.kernel.moneyText
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.StageTarget
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockedParts
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** Peça numa etapa do roteiro; [stage] nulo é a pronta. */
data class PartStage(val partId: UUID, val stage: String?)

/** Custo médio móvel de uma peça·etapa (ADR 0017). */
object PartCost {
    const val INVALID_COST = "Informe o custo unitário em reais, com até duas casas decimais"

    /**
     * O custo digitado num lançamento manual ([text], nulo quando não veio): só no inventário inicial, só por quem vê os
     * custos do estoque ([showsCosts], senão 403) e em reais com até duas casas.
     */
    fun typed(kind: PartMoveKind, text: String?, showsCosts: Boolean): UnitCost? {
        if (text == null) return null
        ensure(kind == PartMoveKind.OPENING) { "Informe o custo somente no inventário inicial" }
        if (!showsCosts) forbidden()
        return UnitCost.of(moneyText(text, Caps.UNIT_PRICE) { INVALID_COST }.amount)
    }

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

/** A reserva automática de [quantity] peças da etapa do [target] para a [need]. */
data class Allocation(val need: StockNeed, val target: StageTarget, val quantity: Int)

/** Regras do saldo de peças por etapa. */
object PartStages {
    /**
     * Quanto da peça·etapa pode ir para uma OS: na pronta, só o que os movimentos trouxeram e ainda não foi reservado
     * ([PartStageTotal.unreserved]), dentro do livre; as peças que outra OS concluiu no lote só entram pela sobra do encerramento
     * dela.
     */
    fun offerable(stage: String?, free: Long, moved: Long): Long = if (stage == null) minOf(free, moved) else free

    /**
     * O oferecível de cada etapa da peça [part] (nula é a pronta): o livre da pronta ([ready]) dentro do que os movimentos
     * trouxeram menos as reservas, e o livre de cada etapa com movimento ([totals]).
     */
    fun offerables(part: UUID, ready: PartBalance?, totals: List<PartStageTotal>): Map<String?, Long> =
        totals.filter { it.partId == part }.associate { total ->
            val free = if (total.stage == null) ready?.free ?: 0 else total.physical - total.reserved
            total.stage to offerable(total.stage, free, total.unreserved)
        }

    /**
     * Reparte o [offerable] de cada etapa de uma peça pelas [needs]: da primeira à última, cada uma pelos seus alvos, na ordem,
     * até a quantidade dela; o oferecível de uma etapa nunca é usado duas vezes.
     */
    fun allocate(offerable: Map<String?, Long>, needs: List<StockNeed>): List<Allocation> {
        val left = offerable.toMutableMap()
        return needs.flatMap { need ->
            var missing = need.quantity.toLong()
            need.targets.mapNotNull { target ->
                val taken = minOf(missing, left[target.stage] ?: 0)
                if (taken <= 0) return@mapNotNull null
                left[target.stage] = (left[target.stage] ?: 0) - taken
                missing -= taken
                Allocation(need, target, taken.toInt())
            }
        }
    }

    /**
     * Fora da pronta, a etapa precisa estar entre as da peça nos roteiros vigentes ([names]); o estorno não confere, para
     * desfazer o lançamento de uma etapa que saiu do roteiro (a origem já é conferida na mesma etapa).
     */
    fun requireStage(move: PartMove, names: List<String>) = ensureNoConflict(
        move.stage == null || move.kind == PartMoveKind.REVERSAL || move.stage in names,
    ) { ABSENT_STAGE }

    /** As peças que o estorno de um apontamento tira do estoque: as concluídas e a do excedente. */
    fun reversed(completed: Map<UUID, Long>, excess: StockedParts?): Set<UUID> = completed.keys + listOfNotNull(excess?.partId)

    /**
     * O estorno de um apontamento tira das prontas as [completed] (peça → quantidade) e desfaz o [excess] que ele pôs no
     * estoque: o livre da pronta ([ready]), com as que a OS do apontamento guarda ([held]), cobre as concluídas mais o excedente
     * pronto, contado uma vez, senão as peças já seguiram (separadas ou montadas); o livre da
     * peça·etapa ([staged]) cobre o excedente de fora da pronta.
     */
    fun requireReversible(
        completed: Map<UUID, Long>,
        excess: StockedParts?,
        ready: Map<UUID, PartBalance>,
        staged: List<PartStageTotal>,
        held: Map<UUID, Long> = emptyMap(),
    ) {
        requireNotGiven(excess, staged)
        val readyExcess = excess?.takeIf { it.stage == null }?.let { mapOf(it.partId to (completed[it.partId] ?: 0) + it.quantity) }
        (completed + readyExcess.orEmpty()).forEach { (part, quantity) ->
            val left = ready[part]?.let { it.free + it.backed(held[part] ?: 0) } ?: 0
            ensureNoConflict(left >= quantity) { "As peças deste apontamento já seguiram no roteiro" }
        }
        val stagedExcess = excess?.takeIf { it.stage != null } ?: return
        ensureNoConflict(current(stagedExcess.partId, stagedExcess.stage, null, staged).free >= stagedExcess.quantity) {
            "O excedente deste apontamento já saiu do estoque"
        }
    }

    /**
     * O excedente pronto não volta se a reserva automática já o deu a uma OS ([takesGivenParts]): conferido antes do livre, que
     * já não conta a pronta dada a uma OS aberta.
     */
    private fun requireNotGiven(excess: StockedParts?, staged: List<PartStageTotal>) {
        val ready = excess?.takeIf { it.stage == null } ?: return
        val total = staged.find { it.partId == ready.partId && it.stage == null }
        ensureNoConflict(!takesGivenParts(null, -ready.quantity, total?.allocated ?: 0, total?.physical ?: 0)) { GIVEN_PARTS }
    }

    /**
     * O saldo que o [PartLedger] confere: o da pronta ([ready]) ou o dos movimentos da [part] na [stage] ([totals], que podem
     * trazer outras peças).
     */
    fun current(part: UUID, stage: String?, ready: PartBalance?, totals: List<PartStageTotal>): PartBalance = if (stage == null) {
        ready ?: PartBalance()
    } else {
        totals.find { it.partId == part && it.stage == stage }?.let { PartBalance(it.physical, it.reserved) } ?: PartBalance()
    }
}

/**
 * Soma dos movimentos de uma peça·etapa ([stage] nulo é a pronta); [allocated], as peças da reserva automática menos as que a
 * sobra das OS encerradas devolveu à oferta ([PartMoveKind.given]); [opened], se o inventário inicial já foi registrado;
 * [writtenOff], as que os ajustes do estoque tiraram ([PartMoveKind.ADJUST]).
 */
data class PartStageTotal(
    val partId: UUID,
    val stage: String?,
    val physical: Long,
    val reserved: Long,
    val allocated: Long,
    val opened: Boolean = false,
    val writtenOff: Long = 0,
) {
    /** O que os movimentos trouxeram menos as reservas manuais e as automáticas. */
    val unreserved: Long get() = physical - reserved - allocated
}

/** Sub-linha da aba Peças: a peça parada numa etapa; [averageCost] só para quem vê custos. */
data class PartStageRow(val stage: String, val physical: Long, val reserved: Long, val free: Long, val averageCost: Money?)

/** As etapas com movimento ([totals]) e o custo médio vigente de cada peça·etapa ([averages]), mostrado só com [costs]. */
data class StagedStock(val totals: List<PartStageTotal>, val averages: Map<PartStage, UnitCost>, val costs: Boolean) {
    /** Custo médio em reais da peça·etapa, ou nulo sem custo ou para quem não vê custos. */
    fun average(part: UUID, stage: String?): Money? = averages[PartStage(part, stage)]?.takeIf { costs }?.let { Money.of(it.amount) }

    /** As etapas da peça fora da pronta, na ordem alfabética do português. */
    fun rows(part: UUID): List<PartStageRow> = totals.filter { it.partId == part }
        .mapNotNull { total ->
            total.stage?.let {
                val balance = PartBalance(total.physical, total.reserved)
                PartStageRow(it, balance.physical, balance.reserved, balance.free, average(part, it))
            }
        }.sortedWith(compareBy(Text.ALPHABETICAL) { it.stage })

    /** As peças que têm movimento em alguma etapa. */
    val parts: Set<UUID> get() = totals.mapTo(HashSet()) { it.partId }
}
