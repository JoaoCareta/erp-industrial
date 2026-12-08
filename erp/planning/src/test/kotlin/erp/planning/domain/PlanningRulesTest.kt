package erp.planning.domain

import erp.production.api.OrderOutput
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.DomainError
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.api.AssemblyEffect
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Movimentos manuais de peças e capacidade de montagem, sem banco. */
@Tag("unit")
class PlanningRulesTest {
    private fun id() = UUID.randomUUID()
    private val part = UUID.randomUUID()
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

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

    @Test fun everyPartOfTheKitNeedsFreeBalance() {
        val other = id()
        val parts = listOf(KitPart(part, "Tampa", 2), KitPart(other, "Base", 1))
        val balances = mapOf(part to PartBalance(10, 4), other to PartBalance(3, 0))
        AssemblyRules.requireFree(3, parts, balances)
        assertEquals("Saldo livre insuficiente para Tampa", conflict { AssemblyRules.requireFree(4, parts, balances) }.message)
        assertEquals(
            "Saldo livre insuficiente para Eixo",
            conflict {
                AssemblyRules.requireFree(1, listOf(KitPart(id(), "Eixo", 1)), balances)
            }.message,
        )
    }

    @Test fun theBalancesJoinEveryReading() {
        val manual = id()
        val separated = id()
        val outside = id()
        val all = PartBalance.all(
            mapOf(part to 10L, outside to 5L),
            mapOf(manual to PartBalance(3, 1)),
            mapOf(separated to AssemblyEffect(2, 1), part to AssemblyEffect(4, 2)),
            setOf(part, manual, separated),
        )
        assertEquals(mapOf(part to PartBalance(6, 2), manual to PartBalance(3, 1), separated to PartBalance(-2, 1)), all)
        assertEquals(mapOf(outside to PartBalance(5, 0)), PartBalance.all(mapOf(outside to 5L), emptyMap(), emptyMap(), null))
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
        assertTrue(physical.needsRestock(physical = BigDecimal("3"), available = BigDecimal("9"), consumed = BigDecimal("3")))
        assertFalse(physical.needsRestock(physical = BigDecimal("4"), available = BigDecimal("0"), consumed = BigDecimal("3")))
        assertEquals(
            Instant.parse("2026-11-19T23:59:59.999999Z") to Instant.parse("2026-11-20T23:59:59.999999Z"),
            physical.window(ZoneOffset.UTC),
        )
        RestockQuery.of(day, day, "physical", BigDecimal.ZERO, 1080)
        RestockQuery.of(day, day, "physical", null, -1080)
        val refusals = listOf(
            { RestockQuery.of(day, day.minusDays(1), "physical", null, null) },
            { RestockQuery.of(day, day, "both", null, null) },
            { RestockQuery.of(day, day, "physical", BigDecimal("-0.01"), null) },
            { RestockQuery.of(day, day, "physical", null, 1081) },
            { RestockQuery.of(day, day, "physical", null, -1081) },
        )
        for (refused in refusals) assertEquals("Confira o período, a base e o limite da reposição", invalid { refused() }.message)
        invalid { RestockQuery.of(day, day.plusYears(2), "physical", null, null) }
    }

    private fun move(kind: PartMoveKind, quantity: Int, origin: UUID? = null, id: UUID = UUID.randomUUID()) =
        PartMove(id, part, kind, quantity, "Inventário", origin)

    private fun event(move: PartMove, physical: Int, reserved: Int) =
        PartEvent(move.id, part, move.kind, move.quantity, physical, reserved, move.reason, move.origin)

    /** Volta ao 10/10, 3.3: o saldo de uma peça soma o roteiro e os movimentos e desconta o que as separações montaram. */
    @Test fun aPartBalanceAddsTheRoutingAndManualMovesAndTakesWhatSeparationsUsed() {
        val balance = PartBalance.of(completed = 40, manual = PartBalance(5, 2), used = 12, separating = 8)
        assertEquals(PartBalance(33, 10), balance)
        assertEquals(23, balance.free)
        assertEquals(PartBalance(0, 0), PartBalance.of(null, null, null, null))
        assertEquals(PartBalance(7, 0), PartBalance.of(7, null, null, null))
    }

    @Test fun movesApplyTheirEffectWithinFreeAndManualReserve() {
        val empty = PartLedger(emptyList())
        val (opening, created) = empty.move(move(PartMoveKind.OPENING, 10), PartBalance())
        assertTrue(created)
        assertEquals(10 to 0, opening.physical to opening.reserved)
        assertEquals(PartMoveKind.OPENING, PartMoveKind.parse("opening"))
        assertThrows<DomainError.Invalid> { PartMoveKind.parse("Opening") }

        val ledger = PartLedger(listOf(opening))
        val balance = PartBalance(10, 0)
        assertEquals(10L, balance.free)
        assertEquals(0 to 4, ledger.move(move(PartMoveKind.RESERVE, 4), balance).first.let { it.physical to it.reserved })
        assertEquals(-3 to 0, ledger.move(move(PartMoveKind.LOSS, 3), balance).first.let { it.physical to it.reserved })
        conflict { ledger.move(move(PartMoveKind.RESERVE, 11), balance) }
        conflict { ledger.move(move(PartMoveKind.LOSS, 11), balance) }
        val lack = conflict { ledger.move(move(PartMoveKind.RELEASE, 1), balance) }
        assertEquals("Reserva manual insuficiente: 0 reservadas, 1 pedida", lack.message)
        val short = conflict { ledger.move(move(PartMoveKind.ASSEMBLY, 12), PartBalance(10, 0)) }
        assertEquals("Saldo livre insuficiente: 10 livres, 12 pedidas", short.message)
        val single = conflict { ledger.move(move(PartMoveKind.ASSEMBLY, 2), PartBalance(1, 0)) }
        assertEquals("Saldo livre insuficiente: 1 livre, 2 pedidas", single.message)
        val one =
            conflict {
                PartLedger(listOf(opening, event(move(PartMoveKind.RESERVE, 1), 0, 1))).move(move(PartMoveKind.RELEASE, 2), balance)
            }
        assertEquals("Reserva manual insuficiente: 1 reservada, 2 pedidas", one.message)
        conflict { ledger.move(move(PartMoveKind.OPENING, 1), balance) }

        val reserve = move(PartMoveKind.RESERVE, 4)
        val reserved = PartLedger(listOf(opening, event(reserve, 0, 4)))
        assertEquals(
            -4 to -4,
            reserved.move(move(PartMoveKind.ASSEMBLE_RESERVED, 4), PartBalance(10, 4)).first.let {
                it.physical to
                    it.reserved
            },
        )
        assertEquals(0 to -4, reserved.move(move(PartMoveKind.RELEASE, 4), PartBalance(10, 4)).first.let { it.physical to it.reserved })
    }

    @Test fun replaysAndReversalsAreExact() {
        val opening = move(PartMoveKind.OPENING, 10)
        val ledger = PartLedger(listOf(event(opening, 10, 0)))
        val (same, created) = ledger.move(opening, PartBalance(10, 0))
        assertFalse(created)
        assertEquals(opening.id, same.id)
        conflict { ledger.move(opening.copy(quantity = 9), PartBalance(10, 0)) }
        conflict { ledger.move(opening.copy(reason = "Outro"), PartBalance(10, 0)) }

        val reversal = ledger.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(10, 0)).first
        assertEquals(-10 to 0, reversal.physical to reversal.reserved)
        conflict { ledger.move(move(PartMoveKind.REVERSAL, 9, origin = opening.id), PartBalance(10, 0)) }
        conflict { ledger.move(move(PartMoveKind.REVERSAL, 10, origin = UUID.randomUUID()), PartBalance(10, 0)) }
        assertThrows<DomainError.Invalid> { ledger.move(move(PartMoveKind.REVERSAL, 10), PartBalance(10, 0)) }
        assertThrows<DomainError.Invalid> { ledger.move(move(PartMoveKind.LOSS, 1, origin = opening.id), PartBalance(10, 0)) }

        val reserve = move(PartMoveKind.RESERVE, 4)
        val reserved = PartLedger(listOf(event(opening, 10, 0), event(reserve, 0, 4)))
        val unreserved = reserved.move(move(PartMoveKind.REVERSAL, 4, origin = reserve.id), PartBalance(10, 4)).first
        assertEquals(0 to -4, unreserved.physical to unreserved.reserved)

        val undone = PartLedger(listOf(event(opening, 10, 0), reversal))
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(0, 0)) }
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = opening.id), PartBalance(20, 0)) }
        val reversalMove = move(PartMoveKind.REVERSAL, 10, origin = opening.id, id = reversal.id)
        conflict { undone.move(move(PartMoveKind.REVERSAL, 10, origin = reversalMove.id), PartBalance(0, 0)) }
    }

    @Test fun capacityIsLimitedByTheScarcestPart() {
        val wheel = UUID.randomUUID()
        val parts = listOf(KitPart(part, "Casinha", 2), KitPart(wheel, "Roda", 4))
        val result = capacity(parts, mapOf(part to PartBalance(9, 1), wheel to PartBalance(13, 0)))
        assertEquals(3L, result.kits)
        assertEquals(listOf(4L, 3L), result.parts.map { it.kits })
        assertEquals(listOf(8L, 13L), result.parts.map { it.free })
        assertEquals(listOf<Any>("Casinha", 2, 9L, 1L), result.parts.first().let { listOf(it.name, it.perKit, it.ready, it.reserved) })
        assertEquals(0L, capacity(parts, mapOf(part to PartBalance(9, 1))).kits)
    }

    @Test fun partHistoryTravelsWithEachEffectAndTheReversalMark() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val loss = PartEntry(key, key, PartMoveKind.LOSS, 3, -3, 0, "Quebra", null, true)
        val reversal = PartEntry(key, key, PartMoveKind.REVERSAL, 3, 3, -1, "Estorno", key, false)
        assertEquals(
            """[{"id":"$key","partId":"$key","kind":"loss","quantity":3,"physical":-3,"reserved":0,"reason":"Quebra",""" +
                """"origin":null,"reversed":true},{"id":"$key","partId":"$key","kind":"reversal","quantity":3,"physical":3,""" +
                """"reserved":-1,"reason":"Estorno","origin":"$key","reversed":false}]""",
            json.writeValueAsString(listOf(loss, reversal)),
        )
        assertEquals("assembleReserved", PartMoveKind.ASSEMBLE_RESERVED.toString())
    }

    @Test fun pieceMovesExplainWhichBalanceIsMissing() {
        val part = id()
        val ledger = PartLedger(emptyList())
        val free = assertThrows<DomainError.Conflict> {
            ledger.move(PartMove(id(), part, PartMoveKind.RESERVE, 20, "Separar", null), PartBalance(physical = 12))
        }
        assertEquals("Saldo livre insuficiente: 12 livres, 20 pedidas", free.message)
        val held = assertThrows<DomainError.Conflict> {
            ledger.move(PartMove(id(), part, PartMoveKind.RELEASE, 1, "Devolver", null), PartBalance(physical = 12))
        }
        assertEquals("Reserva manual insuficiente: 0 reservadas, 1 pedida", held.message)
        val opening = PartEvent(id(), part, PartMoveKind.OPENING, 5, 5, 0, "Inventário", null)
        val repeated = assertThrows<DomainError.Conflict> {
            PartLedger(listOf(opening)).move(PartMove(id(), part, PartMoveKind.OPENING, 5, "De novo", null), PartBalance(5))
        }
        assertEquals("O inventário inicial desta peça já foi registrado", repeated.message)
    }

    /** Volta ao 10/10, 4.10: o histórico filtra até o teto de linhas de uma ficha técnica. */
    @Test fun theHistoryFiltersUpToTheLinesOfASheet() {
        requireHistoryFilter(null)
        requireHistoryFilter(List(200) { UUID.randomUUID() }.toSet())
        val wide = assertThrows<DomainError.Invalid> { requireHistoryFilter(List(201) { UUID.randomUUID() }.toSet()) }
        assertEquals("Filtre até 200 peças", wide.message)
    }
}
