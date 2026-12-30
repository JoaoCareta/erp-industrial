package erp.stock.api.planning

import erp.shared.kernel.GroupId
import erp.shared.kernel.OrderLabel
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import java.time.Instant
import java.util.UUID

/**
 * Saldo de uma peça na fábrica: físico e a parte reservada (manual, separações em aberto e as que as OS abertas guardam). Das
 * guardadas, as [unbacked] já tinham saído do estoque, separadas ou montadas antes de a OS as guardar: não contam na reserva.
 * [holders] dá quantas cada OS guarda, pelo número dela, para a recusa dizer onde a peça está.
 */
data class PartBalance(val physical: Long = 0, val reserved: Long = 0, val unbacked: Long = 0, val holders: Map<Long, Long> = emptyMap()) {
    val free: Long get() = physical - reserved

    /** As que as OS abertas guardam e seguem no estoque: a perda confirmada as leva quando o livre não basta. */
    val held: Long get() = backed(holders.values.sum())

    /** O saldo depois que as OS abertas soltam [quantity] das que guardam. */
    fun released(quantity: Int) = copy(reserved = reserved - quantity)

    /** O rótulo das OS que guardam a peça no estoque, fora a [own], a que pede. */
    fun keepers(own: Long? = null): List<String> =
        if (held > 0) holders.keys.filter { it != own }.sorted().map(OrderLabel::of) else emptyList()

    /** O fim da recusa por falta de livre: com qual OS as outras peças estão e o que fazer; vazio quando nenhuma as guarda. */
    fun guidance(own: Long? = null): String {
        val orders = keepers(own)
        return when (orders.size) {
            0 -> ""
            1 -> ". A ${orders.single()} guarda peças destas: separe os produtos dela no Planejamento ou encerre-a, e a sobra fica livre"
            else ->
                ". As ${orders.joinToString()} guardam peças destas: separe os produtos delas no Planejamento ou encerre-as, " +
                    "e a sobra fica livre"
        }
    }

    /** Das [held] que uma OS guarda, as que seguem no estoque. */
    fun backed(held: Long): Long = maxOf(0, held - unbacked)
}

/**
 * Saldo de peças lido pelo Planejamento para a capacidade e a separação; com [parts], só o delas. É `interface`, não
 * `fun interface`: o Kotlin não aceita valor padrão no método de uma interface funcional.
 */
interface PartStock {
    fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>
}

data class MaterialBalance(
    val materialId: UUID,
    val name: String,
    val unit: String,
    val physical: Quantity,
    val reserved: Quantity,
    val available: Quantity,
    val consumed: Quantity,
)

/** A saída de um item num instante: o consumo real de um material ou as peças montadas numa conferência. */
data class ItemUse(val itemId: UUID, val at: Instant, val quantity: Quantity)

/** Saldos de todos os materiais com o consumo real no intervalo (início, fim]. */
interface MaterialBalances {
    /** Com [material], só a linha dele, lida só da conta, das baixas da janela e das reservas dele. */
    fun between(group: GroupId, plant: PlantId, start: Instant, end: Instant, material: UUID? = null): List<MaterialBalance>

    /** Cada baixa do intervalo, no instante dela, já sem o que a devolução desfez (como [between]); a estornada inteira vem zerada. */
    fun uses(plant: PlantId, start: Instant, end: Instant): List<ItemUse>
}
