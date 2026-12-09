package erp.stock.api

import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.util.UUID

/** Saldo de uma peça na fábrica: físico e a parte reservada (manual mais separações em aberto). */
data class PartBalance(val physical: Long = 0, val reserved: Long = 0) {
    val free: Long get() = physical - reserved
}

/** Implementado pela Produção: peças que passaram pela última etapa do roteiro, por peça cadastrada. */
fun interface CompletedParts {
    fun completed(group: GroupId, plant: PlantId): Map<UUID, Long>
}

/**
 * Saldo de peças lido pelo Planejamento para a capacidade e a separação; com [parts], só o delas. É `interface`, não
 * `fun interface`: o Kotlin não aceita valor padrão no método de uma interface funcional.
 */
interface PartStock {
    fun balances(group: GroupId, plant: PlantId, parts: Set<UUID>? = null): Map<UUID, PartBalance>
}

/** Um lançamento alterou o saldo ou a reserva de uma peça na etapa [stage] (nula é a pronta). */
data class PartMoved(override val plant: PlantId, val partId: UUID, val stage: String? = null) : PlantEvent
