package erp.stock.application

import erp.shared.kernel.PlantId
import erp.stock.api.production.WaitingOrders
import erp.stock.domain.ReservableAccount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.util.UUID

/**
 * Revisão final do PR #44: o encerramento trava as contas da OS numa leitura só, a mesma do apontamento
 * (`lockForReservation`, na ordem do banco). Conta a conta, na ordem do `UUID`, as duas ordens divergiam e o encerramento
 * travava contra a baixa de vários materiais.
 */
@Tag("unit")
class ReleaseLocksTest {
    private val plant = PlantId("fabrica")
    private val order = UUID.randomUUID()
    private val unit = UUID.randomUUID()
    private val locks = mutableListOf<Set<UUID>>()
    private val relinquished = mutableListOf<UUID>()

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    @Test fun theClosureLocksEveryAccountOfTheOrderInOneRead() {
        val (plate, paint, glue) = List(3) { UUID.randomUUID() }
        val accounts = object : MaterialAccounts by unused() {
            override fun lock(plant: PlantId, material: UUID) = error("o encerramento travou conta a conta")

            // A tinta não tem conta na fábrica (OS liberada com falta, composição 5.5a): não há reserva a devolver.
            override fun lockForReservation(plant: PlantId, materials: Collection<UUID>) =
                materials.toSet().also { locks += it }.minus(paint).associateWith { ReservableAccount(unit, BigDecimal.ZERO) }
        }
        val reservations = object : Reservations by unused() {
            override fun relinquishRemaining(plant: PlantId, material: UUID, order: UUID) {
                relinquished += material
            }
        }
        val coverage = ShortageCoverage(accounts, reservations, WaitingOrders { _, _ -> emptyList() })
        val service = ReservationService(accounts, reservations, unused(), unused(), coverage, unused(), unused())
        service.releaseRemaining(plant, order, listOf(glue, paint, plate))
        assertEquals(listOf(setOf(plate, paint, glue)), locks)
        assertEquals(setOf(plate, glue), relinquished.toSet())
    }
}
