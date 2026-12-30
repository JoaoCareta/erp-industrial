package erp.planning.domain

import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.engineering.api.SheetVersion
import erp.production.api.OrderOutput
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.DomainError
import erp.shared.kernel.RouteStep
import erp.stock.api.Separation
import erp.stock.api.planning.PartBalance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Separação e capacidade de montagem e reposição de material, sem banco. */
@Tag("unit")
class PlanningRulesTest {
    private fun id() = UUID.randomUUID()
    private val part = UUID.randomUUID()

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun invalid(block: () -> Unit) = assertThrows<DomainError.Invalid>(block)

    private fun separation(quantity: Int, consumed: Int = 0, cancelled: Boolean = false) = Separation(id(), quantity, consumed, cancelled)

    private fun order(status: OrderStatus = OrderStatus.RELEASED, output: OrderOutput? = null) = OrderView(
        id(), 7, id(), "P-1", "Produto", 1, 10, Instant.EPOCH, Instant.EPOCH, emptyList(), emptyList(), output = output, status = status,
    )

    @Test fun theOrderSeparatesOnlyWhatIsStillMissing() {
        val active = separation(4, consumed = 1)
        val rows = listOf(active, separation(5, cancelled = true))
        assertEquals(4, AssemblyRules.remaining(10, 3, rows))
        AssemblyRules.requireSeparable(order(), 3, rows, 4)
        conflict { AssemblyRules.requireSeparable(order(), 3, rows, 5) }
        conflict { AssemblyRules.requireSeparable(order(OrderStatus.DRAFT), 3, rows, 1) }
        conflict { AssemblyRules.requireSeparable(order(output = OrderOutput(id(), "M-1", "Material", id(), "kg")), 3, rows, 1) }
        assertEquals(active, AssemblyRules.replayed(active, 4))
        conflict { AssemblyRules.replayed(active, 3) }
    }

    /** R2-07: a separação tira primeiro as prontas que a OS guarda, até o que os kits pedem; a peça sem nenhuma guardada fica de fora. */
    @Test fun theSeparationTakesFirstWhatTheOrderHolds() {
        val (cover, base, axle, wheel) = List(4) { id() }
        val parts = mapOf(cover to 2, base to 1, axle to 3, wheel to 1)
        val held = mapOf(cover to 10L, base to 3L, axle to 0L, id() to 5L)
        assertEquals(mapOf(cover to 8, base to 3), AssemblyRules.fromHeld(4, parts, held))
    }

    @Test fun everyPartOfTheKitNeedsFreeBalance() {
        val other = id()
        val parts = listOf(KitPart(part, "Tampa", 2), KitPart(other, "Base", 1))
        val balances = mapOf(part to PartBalance(10, 4), other to PartBalance(3, 0))
        AssemblyRules.requireFree(3, parts, balances, emptyMap())
        assertEquals("Saldo livre insuficiente para Tampa", conflict { AssemblyRules.requireFree(4, parts, balances, emptyMap()) }.message)
        assertEquals(
            "Saldo livre insuficiente para Eixo",
            conflict {
                AssemblyRules.requireFree(1, listOf(KitPart(id(), "Eixo", 1)), balances, emptyMap())
            }.message,
        )
        // A2-26: as que a própria OS guarda somam ao livre na separação dela.
        AssemblyRules.requireFree(5, parts, balances, mapOf(part to 4L, other to 2L))
        val short = conflict { AssemblyRules.requireFree(6, parts, balances, mapOf(part to 6L)) }
        assertEquals("Saldo livre insuficiente para Base", short.message)
        // Decisão de 30/12/2026: a recusa diz com qual outra OS aberta as peças estão, nunca a própria.
        val kept = mapOf(part to PartBalance(10, 10, holders = mapOf(7L to 4L, 12L to 6L)))
        val refusal = conflict { AssemblyRules.requireFree(4, listOf(KitPart(part, "Tampa", 2)), kept, mapOf(part to 4L), own = 7) }
        val guidance = "A OS-0012 guarda peças destas: separe os produtos dela no Planejamento ou encerre-a, e a sobra fica livre"
        assertEquals("Saldo livre insuficiente para Tampa. $guidance", refusal.message)
    }

    @Test fun theRestockQueryChecksTheRequestAndComparesTheChosenBalance() {
        val day = LocalDate.parse("2026-11-20")
        val available = RestockQuery.of(day, day.plusDays(6), "available", BigDecimal("5"), -180)
        assertEquals(RestockBasis.AVAILABLE, available.basis)
        assertEquals(ZoneOffset.ofHours(-3), available.offset)
        assertTrue(available.needsRestock(physical = BigDecimal("9"), available = BigDecimal("5.00"), consumed = BigDecimal("1")))
        assertFalse(available.needsRestock(physical = BigDecimal("1"), available = BigDecimal("6"), consumed = BigDecimal("1")))
        val physical = RestockQuery.of(day, day, "physical", null, null)
        assertNull(physical.offset)
        // Terceiro dia, T2-02: sem limite, a regra do Resumo semanal e do Painel: repõe só com o saldo abaixo do consumo do
        // período, e 0 contra 0 é saldo suficiente. Com limite, o saldo igual ou abaixo dele: o consumo digitado como limite
        // reproduz a planilha (0 contra 0 repõe).
        assertTrue(physical.needsRestock(physical = BigDecimal("2.99"), available = BigDecimal("9"), consumed = BigDecimal("3")))
        assertFalse(physical.needsRestock(physical = BigDecimal("3"), available = BigDecimal("0"), consumed = BigDecimal("3.00")))
        assertFalse(physical.needsRestock(physical = BigDecimal.ZERO, available = BigDecimal.ZERO, consumed = BigDecimal.ZERO))
        val sheet = RestockQuery.of(day, day, "physical", BigDecimal.ZERO, null)
        assertTrue(sheet.needsRestock(physical = BigDecimal.ZERO, available = BigDecimal.ONE, consumed = BigDecimal.ZERO))
        assertEquals(
            Instant.parse("2026-11-19T23:59:59.999999Z") to Instant.parse("2026-11-20T23:59:59.999999Z"),
            physical.window(ZoneOffset.UTC),
        )
        RestockQuery.of(day, day, "physical", BigDecimal.ZERO, 1080)
        RestockQuery.of(day, day, "physical", null, -1080)
        // A2-32 (dia na fábrica): o período invertido diz o que está errado.
        val inverted = invalid { RestockQuery.of(day, day.minusDays(1), "physical", null, null) }
        assertEquals("A data final vem antes da inicial", inverted.message)
        val refusals = listOf(
            { RestockQuery.of(day, day, "both", null, null) },
            { RestockQuery.of(day, day, "physical", BigDecimal("-0.01"), null) },
            { RestockQuery.of(day, day, "physical", null, 1081) },
            { RestockQuery.of(day, day, "physical", null, -1081) },
        )
        for (refused in refusals) assertEquals("Confira o período, a base e o limite da reposição", invalid { refused() }.message)
        invalid { RestockQuery.of(day, day.plusYears(2), "physical", null, null) }
        // ADR 0016: o limite digitado tem no máximo duas casas.
        assertEquals("1.25", RestockQuery.of(day, day, "physical", BigDecimal("1.25"), null).threshold.toString())
        assertEquals(
            "Informe no máximo 2 casas decimais",
            invalid {
                RestockQuery.of(day, day, "physical", BigDecimal("1.125"), null)
            }.message,
        )
    }

    @Test fun capacityIsLimitedByTheScarcestPart() {
        val wheel = UUID.randomUUID()
        val parts = listOf(KitPart(part, "Casinha", 2), KitPart(wheel, "Roda", 4))
        val balances = mapOf(part to PartBalance(9, 1), wheel to PartBalance(13, 0))
        val result = capacity(parts, balances)
        assertEquals(3L, result.kits)
        assertEquals(3L, capacity(parts.reversed(), balances).kits)
        assertEquals(listOf(4L, 3L), result.parts.map { it.kits })
        assertEquals(listOf(8L, 13L), result.parts.map { it.free })
        assertEquals(listOf<Any>("Casinha", 2, 9L, 1L), result.parts.first().let { listOf(it.name, it.perKit, it.ready, it.reserved) })
        assertEquals(0L, capacity(parts, mapOf(part to PartBalance(9, 1))).kits)
        assertThrows<NoSuchElementException> { capacity(emptyList(), emptyMap()) }
    }

    @Test fun kitPartsComeFromThePublishedLinesAndEachLinePointsToItsPart() {
        val wheel = id()
        val pieces =
            listOf(
                PublishedPiece("Casinha", 2, listOf(RouteStep("Corte")), part),
                PublishedPiece("Roda", 4, listOf(RouteStep("Corte")), wheel),
            )
        assertEquals(listOf(KitPart(part, "Casinha", 2), KitPart(wheel, "Roda", 4)), kitParts(pieces))
        val intermediateProduct =
            assertThrows<DomainError.NotFound> { kitParts(listOf(PublishedPiece("Placa branca pintada", 1, listOf(RouteStep("Pintura"))))) }
        assertEquals("Ficha de produto ausente", intermediateProduct.message)
    }

    /**
     * Composição, 6.1: a ficha do produto intermediário entra nas fichas publicadas da OS, com uma peça sem peça cadastrada e o próprio
     * produto intermediário como saída. O Planejamento monta kits: lista só as fichas sem saída, e a do produto intermediário não tem capacidade.
     */
    @Test fun planningListsOnlyKitSheets() {
        val kit = PublishedProduct(id(), "VN2", "Vila Natalina 2", 1)
        val painted = PublishedProduct(id(), "PBP", "Placa branca pintada", 1, "PL")
        assertEquals(listOf(kit), kitProducts(listOf(painted, kit)))
    }

    /**
     * ADR 0020: a versão excluída na Engenharia fica, marcada, enquanto uma OS liberada a usa, porque é aqui que as peças dela
     * são separadas e devolvidas. Só o corpo dela é lido, e a excluída que abastece material segue de fora.
     */
    @Test fun aRemovedVersionStaysWhileAReleasedOrderUsesIt() {
        val (village, house, painted, other) = List(4) { id() }
        val published = listOf(PublishedProduct(village, "VN2", "Vila", 3), PublishedProduct(village, "VN2", "Vila", 1))
        val removed = listOf(
            PublishedProduct(village, "VN2", "Vila", 2),
            PublishedProduct(house, "ZC", "Casinha", 1),
            PublishedProduct(other, "VN1", "Vila", 1),
            PublishedProduct(painted, "PBP", "Placa pintada", 1, "PL"),
        )
        val inUse = (removed + published.first()).mapTo(HashSet()) { SheetVersion(it.productId, it.version) }
        val planned = plannedProducts(published, inUse) { asked ->
            assertEquals(removed.mapTo(HashSet()) { SheetVersion(it.productId, it.version) }, asked)
            removed.map { ProductionSheet(it, emptyList(), emptyList(), emptyMap()) }
        }
        // Por nome, depois por código, e a versão mais nova primeiro.
        val expected = listOf("Casinha ZC 1 true", "Vila VN1 1 true", "Vila VN2 3 false", "Vila VN2 2 true", "Vila VN2 1 false")
        assertEquals(expected, planned.map { "${it.name} ${it.code} ${it.version} ${it.removed}" })
        assertEquals(2, plannedProducts(published, emptySet()) { emptyList() }.size)
    }
}
