package erp.planning.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.stock.api.MaterialBalance
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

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

/** Saída de um item num instante: o consumo real de um material (a devolução no instante da baixa) ou a peça montada. */
data class ItemUse(val itemId: UUID, val at: Instant, val quantity: Quantity)
