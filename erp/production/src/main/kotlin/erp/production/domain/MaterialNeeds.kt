package erp.production.domain

import erp.engineering.api.PublishedCut
import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.shared.kernel.Limits
import erp.shared.kernel.Quantity
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/**
 * Material da OS diante do saldo livre do Estoque: o necessário, o disponível e a falta (composição, 5.4). Na prévia da
 * liberação, [spared] é o que as peças livres do estoque que a OS receberia poupam: a falta é o necessário menos o poupado e
 * o disponível. O produto do kit de produtos (ADR 0028) entra na mesma conta, com o [unitCode] vazio: conta-se em unidades.
 */
data class MaterialAvailability(
    val materialId: UUID,
    val name: String,
    val unitCode: String,
    val required: Quantity,
    val available: Quantity,
    val shortage: Quantity,
    val spared: Quantity = Quantity.ZERO,
)

/**
 * Linha de material da ficha publicada, antes de multiplicar pelo lote. No insumo com rendimento das peças (composição,
 * decisão 2), [cuts] traz o ciclo de cada peça e [loosePerKit] só a parte sem rendimento; nos demais, [loosePerKit] é [perKit].
 */
data class MaterialNeed(
    val materialId: UUID,
    val name: String,
    val unitId: UUID,
    val unitCode: String,
    val perKit: Quantity,
    val loosePerKit: Quantity = perKit,
    val cuts: List<PublishedCut> = emptyList(),
) {
    companion object {
        /**
         * O necessário, o disponível ([available]; sem valor, zero) e a falta de cada material da OS (composição, 5.3). O livre
         * negativo (Economia) não cobre nada e não aumenta a falta: ela nunca passa do necessário.
         */
        fun availability(materials: List<OrderMaterial>, available: Map<UUID, Quantity>): List<MaterialAvailability> =
            materials.map { material ->
                val free = available[material.materialId] ?: Quantity.ZERO
                val missing = uncovered(material.required, free)
                MaterialAvailability(material.materialId, material.name, material.unitCode, material.required, free, missing)
            }

        /** O que o disponível [free] não cobre do [required]. */
        internal fun uncovered(required: Quantity, free: Quantity): Quantity =
            (required - maxOf(free, Quantity.ZERO)).takeIf { it > Quantity.ZERO } ?: Quantity.ZERO

        /** Só os materiais que [available] não cobre, com o que falta de cada um. */
        fun shortage(materials: List<OrderMaterial>, available: Map<UUID, Quantity>): List<MaterialShortage> =
            availability(materials, available).filterNot { it.shortage.isZero }
                .map { MaterialShortage(it.materialId, it.name, it.unitCode, it.shortage) }
    }
}

/**
 * Quanto [pieces] peças levam do insumo que rende [perUnit] peças por unidade (ADR 0022): os ciclos inteiros de [perCycle]
 * unidades que as cobrem ou, sem ciclo, a fração exata, dividida só aqui, nas seis casas do estoque. A reserva e a baixa usam a
 * mesma conta, sobre o total das peças, e por isso a OS inteira consome o que reservou.
 */
internal fun yieldedUnits(pieces: Long, perUnit: Int, perCycle: Int?): BigDecimal =
    perCycle?.let { (Math.ceilDiv(pieces, perUnit.toLong() * it) * it).toBigDecimal() }
        ?: pieces.toBigDecimal().divide(perUnit.toBigDecimal(), Limits.LEDGER_SCALE, RoundingMode.HALF_UP)
