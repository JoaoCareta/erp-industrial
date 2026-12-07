package erp.planning.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.ensure
import erp.stock.api.MaterialBalance
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Quantos minutos o fuso que o navegador informa pode se afastar de UTC: 18 horas. */
const val MAX_OFFSET_MINUTES = 1080

/**
 * O fuso que o navegador informa em [minutes], como no Planejamento e no Painel; nulo sem deslocamento. Além de
 * [MAX_OFFSET_MINUTES], recusa com [refusal].
 */
fun browserOffset(minutes: Int?, refusal: () -> String): ZoneOffset? {
    ensure(minutes == null || minutes in -MAX_OFFSET_MINUTES..MAX_OFFSET_MINUTES, refusal)
    return minutes?.let { ZoneOffset.ofTotalSeconds(Duration.ofMinutes(it.toLong()).toSeconds().toInt()) }
}

/** Versão de produto que pode ser montada com o saldo livre de peças da fábrica. */
data class AssemblyOption(val productId: UUID, val productName: String, val version: Int, val kits: Long, val limitingParts: List<String>)

/** Consumo de materiais nas últimas 168 horas. `expiresAt` indica quando a baixa mais antiga sai da janela. */
data class PlanningWeek(val asOf: Instant, val rows: List<MaterialBalance>, val expiresAt: Instant?)

/** Consultas de planejamento publicadas para o Painel. */
interface PlanningQueries {
    fun week(group: GroupId, plant: PlantId): PlanningWeek

    /** Cada versão usa o mesmo saldo da fábrica; somar os máximos contaria o estoque compartilhado mais de uma vez. */
    fun assembly(group: GroupId, plant: PlantId): List<AssemblyOption>
}

/** Uma movimentação manual alterou o saldo ou a reserva de uma peça. */
data class PartMoved(override val plant: PlantId, val partId: UUID) : PlantEvent

/** Peças foram separadas para montar kits de uma OS. */
data class KitsSeparated(override val plant: PlantId, val orderId: UUID, val kits: Int) : PlantEvent

/** Uma separação de uma OS foi cancelada e as peças voltaram ao saldo livre. */
data class SeparationCancelled(override val plant: PlantId, val orderId: UUID) : PlantEvent
