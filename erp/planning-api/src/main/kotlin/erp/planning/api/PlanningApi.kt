package erp.planning.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Versão de produto que pode ser montada com o saldo livre de peças da fábrica. */
data class AssemblyOption(val productId: UUID, val productName: String, val version: Int, val kits: Long, val limitingParts: List<String>)

/** Quem pede um item pelas fichas e quanto; no kit, também cada produto dele e quantos vão numa unidade. */
data class Source(val id: UUID, val name: String, val quantity: Quantity)

/** A direção da saída do item e a variação do previsto sobre os 15 dias (em fração); [slope] é a inclinação da reta por dia. */
data class FortnightTrend(val direction: Direction, val change: Quantity, val slope: Quantity)

/**
 * Um item na análise da quinzena: a saída de cada um dos 15 dias ([daily]) e o total; o previsto da venda própria (kit e
 * produto); o pedido (previsto mais o que as fichas pedem, por quem em [sources]); o livre, o que já está em produção (kit,
 * produto e produto intermediário) e a sugestão: comprar, produzir ou montar. [unit] é a do material e do produto intermediário.
 */
data class FortnightItem(
    val id: UUID,
    val name: String,
    val unit: String?,
    val daily: List<Quantity>,
    val total: Quantity,
    val trend: FortnightTrend,
    val forecast: Quantity?,
    val demand: Quantity,
    val free: Quantity,
    val inProduction: Quantity?,
    val suggestion: Quantity,
    val sources: List<Source>,
    val lines: List<Source> = emptyList(),
)

/** A tendência e a sugestão da quinzena: a saída de [from] até [until] (hoje) e a sugestão até [next], em cinco áreas. */
data class FortnightView(
    val asOf: Instant,
    val expiresAt: Instant,
    val from: LocalDate,
    val until: LocalDate,
    val next: LocalDate,
    val materials: List<FortnightItem>,
    val intermediateProducts: List<FortnightItem>,
    val parts: List<FortnightItem>,
    val products: List<FortnightItem>,
    val bundles: List<FortnightItem>,
)

/** A tendência e a sugestão da quinzena, publicada para o Painel. */
fun interface PlanningFortnight {
    fun fortnight(group: GroupId, plant: PlantId): FortnightView
}

/** Consultas de planejamento publicadas para o Painel. */
fun interface PlanningQueries {
    /** Cada versão usa o mesmo saldo da fábrica; somar os máximos contaria o estoque compartilhado mais de uma vez. */
    fun assembly(group: GroupId, plant: PlantId): List<AssemblyOption>
}

/** Peças foram separadas para montar kits de uma OS. */
data class KitsSeparated(override val plant: PlantId, val orderId: UUID, val kits: Int) : PlantEvent

/** Uma separação de uma OS foi cancelada e as peças voltaram ao saldo livre. */
data class SeparationCancelled(override val plant: PlantId, val orderId: UUID) : PlantEvent

/** Para onde a saída de um item anda na quinzena: subindo, caindo ou estável. */
enum class Direction(override val key: String) : Keyed {
    UP("up"),
    DOWN("down"),
    STEADY("steady"),
    ;

    override fun toString() = key
}

/** Unidades de um produto ou kit vendidas na data comercial: a venda confirmada, sem a cancelada. */
data class DaySale(val productId: UUID, val date: LocalDate, val units: Long)

/** As vendas de cada dia entre [from] e [until], inclusive. Implementado por Vendas (`sales.adapters.persistence.JdbcSalesHistory`). */
fun interface SalesHistory {
    fun sold(plant: PlantId, from: LocalDate, until: LocalDate): List<DaySale>
}
