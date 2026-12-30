package erp

import erp.production.api.FinishedBalance
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.application.KitReceiptRepository
import erp.production.application.OrderProgress
import erp.production.domain.KitCheck
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.StageReport
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.stock.api.AssemblyStock
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * A1 (21/12/2026): a perda da unidade que terminou o roteiro do produto e não foi conferida, apontada na conferência. Ela conta
 * como uma perda na última etapa do roteiro do produto: sai do "Por conferir", leva primeiro as unidades da própria OS e, delas
 * não sobrando, as separadas, que a separação dá por consumidas.
 */
@Tag("unit")
class FinishedLossTest {
    private fun id() = UUID.randomUUID()
    private val now = Instant.parse("2026-12-21T12:00:00Z")
    private val routed = ProductionOrder(
        id(), 7, id(), "KN", "Kit Ninja", 1, 10, now, now,
        listOf(OrderPiece("Casinha", 2, listOf(RouteStep("Corte")), id())), emptyList(),
        productSteps = listOf(RouteStep("Embalagem")),
    )

    /** A Embalagem, a etapa do roteiro do produto, que vem depois da única peça. */
    private fun packing(done: Int, lost: Int = 0) = StageReport(id(), 1, 0, done, emptyList(), null, now, lost)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    @Test fun aLossAfterTheRouteIsLostAndLeavesTheKitsToCheck() {
        val reports = listOf(packing(8, lost = 2))
        val lost = routed.inWork(finishedLost = 1)
        assertEquals(listOf(2L, 3L), listOf(routed.inWork(), lost).map { ReceiptPolicy.lostKits(it, reports) })
        assertEquals(2, ReceiptPolicy.routeLost(routed, reports))
        assertEquals(listOf(3L, 2L), listOf(routed.inWork(), lost).map { ReceiptPolicy.unchecked(it, 5, 0, finished = 8) })
        val ten = Quantity.of(BigDecimal.TEN)
        assertEquals(FinishedBalance(5, 2, ten, 2, false), ReceiptPolicy.balance(10, 5, ten, 2, lostOutside = 1))
        assertEquals(FinishedBalance(9, 0, ten, 0, false), ReceiptPolicy.balance(10, 9, ten, 0, lostOutside = 2))
        // Falta ao menos o complemento que está no terceiro e o que ninguém conferiu (achado 8 do manual).
        val replaced = ReceiptPolicy.balance(10, 8, ten, 0, lostOutside = 1)
        assertEquals(listOf(1, 2), listOf(0L, 1L).map { ReceiptPolicy.withMade(replaced, away = it, unchecked = 1).remaining })
    }

    /** Só a OS de unidades com roteiro do produto tem a perda; sem ele, a unidade se forma na conferência. */
    @Test fun onlyAnOrderWithAProductRouteHasALossAfterIt() {
        assertTrue(routed.finishedLossAllowed)
        val loose = routed.copy(productSteps = emptyList())
        val intermediate = routed.copy(output = OrderOutput(id(), "MDF-C", "MDF cortado", id(), "UN"))
        for (order in listOf(loose, intermediate)) {
            assertFalse(order.finishedLossAllowed)
        }
    }

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    /** Lidas juntas, só a OS de unidades com roteiro do produto chega ao repositório da perda; as outras ficam com zero. */
    @Test fun onlyAnOrderWithAProductRouteReadsItsLoss() {
        val asked = mutableListOf<UUID>()
        val receipts = object : KitReceiptRepository by unused() {
            override fun finishedLost(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long> {
                asked += orders
                return orders.associateWith { 1L }
            }
        }
        val assembly = object : AssemblyStock by unused() {
            override fun forOrders(plant: PlantId, orders: Collection<UUID>) = emptyMap<UUID, List<Separation>>()
        }
        val loose = routed.copy(id = id(), productSteps = emptyList())
        val intermediate = routed.copy(id = id(), output = OrderOutput(id(), "MDF-C", "MDF cortado", id(), "UN"))
        val progress = OrderProgress(unused(), unused(), receipts, unused(), assembly, unused(), unused())
        val read = progress.orders(PlantId("fabrica"), listOf(loose, routed, intermediate), emptyMap())
        assertEquals(listOf(routed.id), asked)
        assertEquals(listOf(0L, 1L, 0L), read.map { it.finishedLost })
    }

    /**
     * O caso do A1: a separação de 10 unidades passou pelo roteiro, foi conferida e recontada de 10 para 9. A unidade que falta
     * segura o encerramento; a perda dela vai para a separação, que fica inteira consumida, e a OS encerra.
     */
    @Test fun aLossAfterARecountDownTakesTheSeparatedKitAndFreesTheClosure() {
        val separation = Separation(id(), 10, 9, cancelled = false)
        val reports = listOf(packing(10))
        val open = routed.inWork(listOf(separation))
        conflict { SeparatedKits.requireClosable(open, reports) }
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(open, reports, received = 9))
        val lost = routed.inWork(listOf(separation), finishedLost = 1)
        assertEquals(mapOf(separation.id to 1), SeparatedKits.lost(lost, reports, received = 9))
        SeparatedKits.requireClosable(lost.with(separation.copy(consumed = 10, lost = 1)), reports)
    }

    /** Com uma unidade da própria OS sem conferência e uma separada aberta, a perda leva a da OS, como a perda no Kanban. */
    @Test fun aLossAfterTheRouteTakesTheOrdersOwnKitFirst() {
        val separation = Separation(id(), 5, 5, cancelled = false)
        val order = routed.inWork(listOf(separation), finishedLost = 1)
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(order, listOf(packing(10)), received = 9))
        fun open(lost: Long) = routed.inWork(listOf(separation.copy(consumed = 4)), finishedLost = lost)
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(open(1), listOf(packing(10)), received = 8))
        assertEquals(mapOf(separation.id to 1), SeparatedKits.lost(open(2), listOf(packing(10)), 8))
    }

    @Test fun aLossAfterTheRouteNeedsTheProductRoute() {
        ReceiptPolicy.requireKitEntry(quantity = 0, lost = 1, lossAllowed = true)
        ReceiptPolicy.requireKitEntry(quantity = 2, lost = 1, lossAllowed = true)
        ReceiptPolicy.requireKitEntry(quantity = 1, lost = 0, lossAllowed = true)
        assertEquals(
            "A perda depois do roteiro exige o roteiro do produto na ficha",
            invalid { ReceiptPolicy.requireKitEntry(quantity = 0, lost = 1) }.message,
        )
        assertEquals(
            "Informe um número inteiro a partir de 1",
            invalid { ReceiptPolicy.requireKitEntry(quantity = 0, lost = 0, lossAllowed = true) }.message,
        )
    }

    /**
     * Conferidas e perdidas cabem juntas no "Por conferir" (o lote que falta sem as unidades com terceiros, até o que terminou o
     * roteiro); a recusa diz quantas ele tem. A repetição da chave compara as duas partes.
     */
    @Test fun aLossAfterTheRouteStaysWithinTheKitsToCheck() {
        fun accepts(entry: KitCheck, previous: KitCheck? = null, partners: Long = 0, unchecked: Long = 2) =
            ReceiptPolicy.acceptsKits(routed.inWork(), entry, previous, remaining = 3, withPartners = { partners }, external = false) {
                unchecked
            }
        assertTrue(accepts(KitCheck(0, 1)))
        assertTrue(accepts(KitCheck(1, 1)))
        assertFalse(accepts(KitCheck(0, 1), previous = KitCheck(0, 1)))
        assertFalse(accepts(KitCheck(1, 1), previous = KitCheck(1, 1), unchecked = 0))
        conflict { accepts(KitCheck(0, 2), previous = KitCheck(0, 1)) }
        conflict { accepts(KitCheck(1, 1), previous = KitCheck(1, 0)) }
        conflict { accepts(KitCheck(0, 0)) }
        val beyond = "A perda passa do que terminou o roteiro sem conferência: ela"
        assertEquals("$beyond tem 2 unidades para conferir", conflict { accepts(KitCheck(2, 1)) }.message)
        assertEquals("$beyond tem 3 unidades para conferir", conflict { accepts(KitCheck(3, 1), unchecked = 3) }.message)
        assertEquals("Confira a liberação, o saldo da OS e o lote informado", conflict { accepts(KitCheck(4, 0), unchecked = 4) }.message)
        assertEquals("$beyond tem 1 unidade para conferir", conflict { accepts(KitCheck(0, 2), partners = 2) }.message)
        assertEquals("$beyond não tem unidade para conferir", conflict { accepts(KitCheck(0, 1), unchecked = 0) }.message)
        assertEquals("$beyond não tem unidade para conferir", conflict { accepts(KitCheck(0, 1), partners = 5) }.message)
        assertTrue(accepts(KitCheck(0, 1), partners = 1))
    }

    /** A chave já usada: a conferência, a perda ou as duas gravadas com ela; nenhuma, a chave é nova. */
    @Test fun aKeyRecordsItsCheckAndItsLoss() {
        assertNull(KitCheck.recorded(null, null))
        assertEquals(KitCheck(2, 0), KitCheck.recorded(2, null))
        assertEquals(KitCheck(0, 1), KitCheck.recorded(null, 1))
        assertEquals(KitCheck(2, 1), KitCheck.recorded(2, 1))
    }
}
