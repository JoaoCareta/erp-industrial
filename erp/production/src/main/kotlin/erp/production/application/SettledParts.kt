package erp.production.application

import erp.production.domain.PartCount
import erp.production.domain.ProductionOrder
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import org.springframework.stereotype.Component
import java.util.UUID

/** O total das peças das OS encerradas da fábrica (ADR 0045); quem grava já travou a OS e as peças dela. */
interface SettledPartTotals {
    fun totals(plant: PlantId): Map<UUID, PartCount>

    /** Soma as [parts] da OS [order] ao total e a marca como somada. */
    fun settle(plant: PlantId, order: UUID, parts: Map<UUID, PartCount>)

    /** Tira do total as [parts] da OS [order], as mesmas que o [settle] somou, e desfaz a marca. */
    fun reopen(plant: PlantId, order: UUID, parts: Map<UUID, PartCount>)
}

/**
 * A OS encerrada entra num total gravado, e a leitura do saldo não relê a história dela (ADR 0045). A conta é a mesma das OS
 * abertas ([CompletedOrderParts.counted]), feita uma vez no encerramento ([settle]). O que ainda muda a história depois dele (a
 * recontagem, a volta e a reposição do terceiro) passa pelo [revise]. Roda na transação do comando, com a OS travada.
 */
@Component
class SettledParts(
    private val orders: OrderRepository,
    private val totals: SettledPartTotals,
    private val completed: CompletedOrderParts,
    private val assembly: AssemblyStock,
) {
    /** Trava todas as peças que a OS soma, depois dela e antes dos materiais e dos acabados (ADR 0010). */
    fun lock(plant: PlantId, order: ProductionOrder) =
        assembly.lockParts(plant, completed.parts(order) + assembly.used(plant, order.id).keys)

    /** Soma a OS [id], já encerrada e com as peças travadas ([lock]). */
    fun settle(plant: PlantId, id: UUID) = totals.settle(plant, id, counted(plant, orders.required(plant, id)))

    /**
     * Faz a [change], que mexe na história da OS [id]. A já somada sai do total com a conta de antes e volta com a de depois; a
     * aberta e a encerrada antes do total são contadas pela história, e só a [change] roda.
     */
    fun <T> revise(plant: PlantId, id: UUID, change: () -> T): T {
        val order = orders.required(plant, id)
        if (order.partsSettledAt == null) return change()
        lock(plant, order)
        totals.reopen(plant, id, counted(plant, order))
        return change().also { settle(plant, id) }
    }

    private fun counted(plant: PlantId, order: ProductionOrder) = completed.counted(plant, order, assembly.used(plant, order.id))
}
