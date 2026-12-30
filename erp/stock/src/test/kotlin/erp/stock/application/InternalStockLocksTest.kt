package erp.stock.application

import erp.engineering.api.MaterialReference
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.stock.api.InternalReceiving
import erp.stock.api.production.WaitingOrders
import erp.stock.domain.StockAccount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID

/**
 * A fila das OS com falta só vale lida com a conta do material travada, inclusive na conferência que só tem perda: a OS que encerra
 * no meio trava a mesma conta e já saiu da fila quando ela é lida.
 */
@Tag("unit")
class InternalStockLocksTest {
    private val calls = mutableListOf<String>()

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    private fun received(quantity: Int, lost: Int): List<String> {
        val material = MaterialReference(UUID.randomUUID(), "CH", "Chassi", UUID.randomUUID(), "UN")
        val account = StockAccount(material.id, material.code, material.name, material.unitId, material.unitCode)
        val accounts = object : MaterialAccounts by unused() {
            override fun open(plant: PlantId, reference: MaterialReference) = account.also { calls += "trava" }

            override fun lock(plant: PlantId, material: UUID) = account.also { calls += "trava" }

            override fun append(movement: NewMovement) {
                calls += "entrada de ${movement.quantity}"
            }
        }
        val lots = object : InternalLots by unused() {
            override fun record(
                plant: PlantId,
                receiving: InternalReceiving,
                movement: UUID?,
                actor: Actor,
                actorName: String,
                at: LocalDateTime,
            ) {
                calls += "conferência"
            }
        }
        val waiting = WaitingOrders { _, _ -> emptyList<Nothing>().also { calls += "fila" } }
        InternalStockService(accounts, lots, ShortageCoverage(accounts, unused(), waiting), Clock.systemUTC())
            .receive(PlantId("fabrica"), InternalReceiving(UUID.randomUUID(), UUID.randomUUID(), material, quantity, lost), ACTOR, "Ana")
        return calls.toList().also { calls.clear() }
    }

    @Test fun everyCheckLocksTheAccountBeforeReadingTheQueue() {
        assertEquals(listOf("trava", "entrada de ${BigDecimal(3)}", "conferência", "fila"), received(3, 1))
        assertEquals(listOf("trava", "conferência", "fila"), received(0, 2))
    }

    private companion object {
        val ACTOR = Actor("teste", "conferente")
    }
}
