package erp

import erp.engineering.api.ProductionCatalog
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.production.api.OrderPiece
import erp.production.application.KitReceiptRepository
import erp.production.application.OrderProgress
import erp.production.application.ReceivedAt
import erp.production.application.StageReports
import erp.production.domain.HeldLine
import erp.production.domain.LostPart
import erp.production.domain.LostParts
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageReport
import erp.production.domain.StepTotal
import erp.production.domain.TakenParts
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.AssemblyStock
import erp.stock.api.Separation
import erp.stock.api.production.HeldLoss
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.lang.reflect.Proxy
import java.time.Instant
import java.util.UUID

/**
 * As peças que a OS aberta guarda e que saem dela sem um apontamento (decisão de 30/12/2026): a que quebra no estoque
 * ([LostParts]) e a que a separação antiga levou sem gravar ([TakenParts]). A OS de 100 Painéis (1 por kit) corta e pinta.
 */
@Tag("unit")
class HeldPartsRulesTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val later = now.plusSeconds(60)
    private val part = UUID.randomUUID()
    private val panel = OrderPiece("Painel", 1, listOf(RouteStep("Corte"), RouteStep("Pintura")), part)
    private val order =
        ProductionOrder(UUID.randomUUID(), 3, UUID.randomUUID(), "PN", "Painel", 1, 100, now, now, listOf(panel), emptyList())

    private fun painted(done: Int, at: Instant = now) = StageReport(UUID.randomUUID(), 0, 1, done, emptyList(), "Ana", at)

    private fun packed(done: Int) = StageReport(UUID.randomUUID(), 1, 0, done, emptyList(), "Ana", now)

    private fun separation(kits: Int, held: Int = 0, consumed: Int = 0, cancelled: Boolean = false, before: Int = 0) =
        Separation(UUID.randomUUID(), kits, consumed, cancelled, before, mapOf(part to held).filterValues { it > 0 }, madeAt = later)

    /** Quantas a OS guarda, com [done] pintadas e nenhum kit fora. */
    private fun held(work: OrderInWork, done: Long) = ProductionOrder
        .heldParts(listOf(work), mapOf(work.order.id to listOf(StepTotal(work.order.id, 0, 1, done))), emptyMap()) { listOf(part) }
        .getValue(work.order.id)[part]

    private fun recovered(work: OrderInWork, reports: List<StageReport>, checked: Long = 0): List<Int?> =
        TakenParts.of(work, reports) { checked }.separations.map { it.held[part] }

    /** A peça que quebra sai do que a OS guarda e dos kits que fecham; a produzida segue produzida, e a caixa não volta. */
    @Test fun aLostPartLeavesTheOrderAndItsKits() {
        val loss = LostPart(UUID.randomUUID(), 0, 3, now)
        val broken = order.copy(lostParts = listOf(loss))
        val reports = listOf(painted(30))
        assertEquals(listOf<Long?>(30, 27), listOf(order, broken).map { held(it.inWork(), 30) })
        assertEquals(listOf(30L, 27L), listOf(order, broken).map { RoutingProgress.finished(it.inWork(), reports) })
        assertEquals(listOf(30L, 30L), listOf(order, broken).map { RoutingProgress.boxed(it.inWork(), reports) })
        val progress = mapOf(broken.id to listOf(StepTotal(broken.id, 0, 1, 30)))
        assertEquals(mapOf(part to 30L), ProductionOrder.completedParts(listOf(broken), progress) { emptyList() })
        val undone = LostParts.undone(listOf(broken, order.copy(id = UUID.randomUUID())), loss.movementId, UUID(0, 1))
        assertEquals(mapOf(broken.id to listOf(LostPart(UUID(0, 1), 0, -3))), undone)
        assertEquals(mapOf(broken.id to 3), LostParts.quantities(undone))
        assertEquals(30L, held(broken.copy(lostParts = broken.lostParts + undone.getValue(broken.id)).inWork(), 30))
    }

    /** A perda sai da primeira OS dada, linha a linha, e só o resto da seguinte; sem o bastante, é recusada. */
    @Test fun aLossIsSharedInTheOrderGiven() {
        val (recent, old) = UUID.randomUUID() to UUID.randomUUID()
        val kept = listOf(recent to listOf(HeldLine(0, part, 2), HeldLine(2, part, 1)), old to listOf(HeldLine(0, part, 5)))
        fun share(quantity: Int) = LostParts.share(HeldLoss(part, UUID(0, 1), quantity), kept)
        fun lost(index: Int, quantity: Int) = LostPart(UUID(0, 1), index, quantity)
        assertEquals(mapOf(recent to listOf(lost(0, 2))), share(2))
        val both = share(7)
        assertEquals(mapOf(recent to listOf(lost(0, 2), lost(2, 1)), old to listOf(lost(0, 4))), both)
        assertEquals(mapOf(recent to 3, old to 4), LostParts.quantities(both))
        val refusal = assertThrows<DomainError.Conflict> { share(9) }
        assertEquals("O saldo da peça mudou durante o lançamento: tente de novo", refusal.message)
    }

    /** A separação antiga de 10 não gravou nada; as 10 saem das 30 que a OS tinha pintado, que passa a guardar 20. */
    @Test fun anOldSeparationTookThePartsTheOrderHadFinished() {
        val work = order.inWork(listOf(separation(10)))
        assertTrue(TakenParts.unclear(work))
        assertEquals(listOf(10), recovered(work, listOf(painted(30))))
        assertEquals(20L, held(TakenParts.of(work, listOf(painted(30))) { 0 }, 30))
        // Duas separações: a segunda só leva o que a primeira deixou.
        assertEquals(listOf(10, 20), recovered(order.inWork(listOf(separation(10), separation(25))), listOf(painted(30))))
        // Com 5 prontas do estoque gravadas, só as outras 5 vieram das pintadas.
        val ready = order.copy(stockParts = listOf(StockPart(UUID.randomUUID(), 0, 2, 5, null)))
        assertEquals(listOf(10), recovered(ready.inWork(listOf(separation(10, held = 5))), listOf(painted(30))))
    }

    /** O que a OS ainda não tinha, ou os kits dela já tinham levado, a separação tirou do livre. */
    @Test fun anOldSeparationNeverTakesWhatTheOrderDidNotHave() {
        val work = order.inWork(listOf(separation(10)))
        assertEquals(listOf(null), recovered(work, listOf(painted(30, later.plusSeconds(1)))))
        assertEquals(listOf(null), recovered(work, listOf(painted(30).copy(reversed = true))))
        assertEquals(listOf(5), recovered(work, listOf(painted(30)), checked = 25))
        val routed = order.copy(productSteps = listOf(RouteStep("Embalagem"))).inWork(listOf(separation(10, before = 28)))
        assertEquals(listOf(2), recovered(routed, listOf(painted(30), packed(28))))
        // A Embalagem apontada depois levou os kits da própria separação: as peças seguem sendo dela.
        val drained = order.copy(productSteps = listOf(RouteStep("Embalagem"))).inWork(listOf(separation(10)))
        assertEquals(listOf(10), recovered(drained, listOf(painted(30), packed(10))))
    }

    /** A separação que gravou tudo, a que ainda não foi gravada e a OS encerrada não precisam da conta. */
    @Test fun aSeparationThatRecordedEverythingIsLeftAlone() {
        assertFalse(TakenParts.unclear(order.inWork(listOf(separation(10, held = 10)))))
        assertFalse(TakenParts.unclear(order.inWork(listOf(separation(10, cancelled = true)))))
        assertFalse(TakenParts.unclear(order.inWork(listOf(separation(10).copy(madeAt = null)))))
        assertFalse(TakenParts.unclear(order.copy(closedAt = now).inWork(listOf(separation(10)))))
        // Das 10, só 4 eram da OS, que não tinha mais nenhuma: as outras 6 vieram do livre.
        val partly = order.inWork(listOf(separation(10, held = 4)))
        assertEquals(listOf(4), recovered(partly, listOf(painted(4))))
    }

    /** A OS antiga não gravou a peça cadastrada: com a da ficha, a peça separada não conta também como kit da OS. */
    @Test fun aLegacyOrderDoesNotCountTheSeparatedPartsAsKits() {
        val legacy = order.copy(pieces = listOf(panel.copy(partId = null)))
        val separated = listOf(separation(10, held = 10))
        assertEquals(20L, RoutingProgress.finished(legacy.inWork(separated, parts = listOf(part)), listOf(painted(30))))
        assertEquals(20L, RoutingProgress.finished(order.inWork(separated), listOf(painted(30))))
        // Com roteiro do produto, as 30 que ela guarda saem na separação dela: o lote inteiro ainda cabe.
        val routed = legacy.copy(productSteps = listOf(RouteStep("Embalagem"))).inWork(parts = listOf(part))
        assertEquals(100, SeparatedKits.room(routed, listOf(painted(30)), mapOf(part to 30L)))
    }

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("fora do caso: ${method.name}")
        } as T

    /**
     * Só a OS antiga com separação ou roteiro do produto lê a ficha, e só a separação que não gravou tudo lê os apontamentos e
     * as conferências, uma vez para todas; a OS nova sem separação sai como entrou.
     */
    @Test fun theFicheAndTheReportsAreReadOnlyForOldSeparations() {
        val legacy = order.copy(pieces = listOf(panel.copy(partId = null)), groupId = GroupId("grupo"))
        val plain = order.copy(id = UUID.randomUUID(), productId = UUID.randomUUID())
        val asked = mutableListOf<String>()
        val sheet = ProductionSheet(
            PublishedProduct(legacy.productId, "PN", "Painel", 1),
            listOf(PublishedPiece("Painel", 1, panel.steps, part)),
            emptyList(),
            emptyMap(),
        )
        val catalog = object : ProductionCatalog by unused() {
            override fun sheets(group: GroupId, versions: Set<SheetVersion>) = listOf(sheet).also { asked += "ficha de ${group.value}" }
        }
        val reports = object : StageReports by unused() {
            override fun forOrders(plant: PlantId, orders: Collection<UUID>) =
                orders.associateWith { listOf(painted(30)) }.also { asked += "apontamentos de ${orders.size}" }
        }
        val receipts = object : KitReceiptRepository by unused() {
            override fun finishedLost(plant: PlantId, orders: Collection<UUID>) = emptyMap<UUID, Long>()

            override fun receivedAt(plant: PlantId, orders: Collection<UUID>) =
                listOf(ReceivedAt(legacy.id, now, 25), ReceivedAt(legacy.id, later.plusSeconds(1), 1)).also { asked += "conferências" }
        }
        val separated = mutableMapOf(legacy.id to listOf(separation(10)))
        val assembly = object : AssemblyStock by unused() {
            override fun forOrders(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<Separation>> = separated
        }
        val progress = OrderProgress(unused(), reports, receipts, unused(), assembly, unused(), catalog)
        val read = progress.orders(PlantId("fabrica"), listOf(legacy, plain), emptyMap())
        assertEquals(listOf("ficha de grupo", "apontamentos de 1", "conferências"), asked)
        // Das 30 pintadas, 25 já tinham saído nas unidades conferidas e 1 saiu depois: a OS só tinha 4 para a separação.
        assertEquals(listOf(4), read.first().separations.map { it.held[part] })
        assertEquals(listOf(part), read.first().parts)
        assertSame(plain, read.last().order)
        asked.clear()
        separated.clear()
        progress.orders(PlantId("fabrica"), listOf(legacy, plain), emptyMap())
        assertEquals(emptyList<String>(), asked)
        // Com roteiro do produto, a primeira separação já precisa saber quais peças a OS guarda.
        val routed = legacy.copy(productSteps = listOf(RouteStep("Embalagem")))
        assertEquals(listOf(part), progress.orders(PlantId("fabrica"), listOf(routed), emptyMap()).single().parts)
        assertEquals(listOf("ficha de grupo"), asked)
        // Encerrada sem separação, não terá a primeira: a ficha fica fechada.
        asked.clear()
        progress.orders(PlantId("fabrica"), listOf(routed.copy(closedAt = later)), emptyMap())
        assertEquals(emptyList<String>(), asked)
    }
}
