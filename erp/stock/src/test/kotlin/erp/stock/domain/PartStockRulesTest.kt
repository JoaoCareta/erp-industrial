package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Page
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.api.AssemblyEffect
import erp.stock.api.PartBalance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.util.UUID

/** Saldo e lançamentos manuais de peças, sem banco. */
@Tag("unit")
class PartStockRulesTest {
    private fun id() = UUID.randomUUID()
    private val part = UUID.randomUUID()
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun move(kind: PartMoveKind, quantity: Int, origin: UUID? = null, id: UUID = UUID.randomUUID()) =
        PartMove(id, part, kind, quantity, "Inventário", origin)

    private fun event(move: PartMove, physical: Int, reserved: Int) =
        PartEvent(move.id, part, move.kind, move.quantity, physical, reserved, move.reason, move.origin)

    /** Volta ao 10/10, 3.3: o saldo de uma peça soma o roteiro e os movimentos e desconta o que as separações montaram. */
    @Test fun aPartBalanceAddsTheRoutingAndManualMovesAndTakesWhatSeparationsUsed() {
        val balance = PartBalances.of(completed = 40, manual = PartBalance(5, 2), used = 12, separating = 8)
        assertEquals(PartBalance(33, 10), balance)
        assertEquals(23, balance.free)
        assertEquals(PartBalance(0, 0), PartBalances.of(null, null, null, null))
        assertEquals(PartBalance(7, 0), PartBalances.of(7, null, null, null))
    }

    @Test fun theBalancesJoinEveryReading() {
        val manual = id()
        val separated = id()
        val outside = id()
        val all = PartBalances.all(
            mapOf(part to 10L, outside to 5L),
            mapOf(manual to PartBalance(3, 1)),
            mapOf(separated to AssemblyEffect(2, 1), part to AssemblyEffect(4, 2)),
            setOf(part, manual, separated),
        )
        assertEquals(mapOf(part to PartBalance(6, 2), manual to PartBalance(3, 1), separated to PartBalance(-2, 1)), all)
        assertEquals(mapOf(outside to PartBalance(5, 0)), PartBalances.all(mapOf(outside to 5L), emptyMap(), emptyMap(), null))
    }

    /**
     * O detalhe separa o físico pela origem: produzidas nas OS, inventário e ajustes, e o que a montagem usou (separações e
     * lançamentos de montagem, menos os estornos deles). Sempre físico = produzidas + ajustes - montadas.
     */
    @Test fun aPartDetailSplitsWhereThePhysicalCameFrom() {
        val history = Page(emptyList<PartEntry>(), null)
        val manual = listOf(
            PartMoveTotal(PartMoveKind.OPENING, null, 20, 0),
            PartMoveTotal(PartMoveKind.RESERVE, null, 0, 3),
            PartMoveTotal(PartMoveKind.ASSEMBLY, null, -6, 0),
            PartMoveTotal(PartMoveKind.REVERSAL, PartMoveKind.ASSEMBLY, 2, 0),
            PartMoveTotal(PartMoveKind.ASSEMBLE_RESERVED, null, -2, -2),
            PartMoveTotal(PartMoveKind.LOSS, null, -1, 0),
            PartMoveTotal(PartMoveKind.REVERSAL, PartMoveKind.LOSS, 1, 0),
        )
        val detail = PartDetail.of(part, "CH-A", "Chalé A", 30, manual, AssemblyEffect(5, 10), history)
        assertEquals(PartDetail(part, "CH-A", "Chalé A", 30, 20, 11, 39, 11, 28, history), detail)
        assertEquals(detail.physical, detail.produced + detail.adjusted - detail.assembled)
        assertEquals(
            """{"partId":"$part","code":"CH-A","name":"Chalé A","produced":30,"adjusted":20,"assembled":11,"physical":39,""" +
                """"reserved":11,"free":28,"history":{"items":[],"next":null}}""",
            json.writeValueAsString(detail),
        )
        val empty = PartDetail.of(part, "CH-A", "Chalé A", null, emptyList(), null, history)
        assertEquals(PartDetail(part, "CH-A", "Chalé A", 0, 0, 0, 0, 0, 0, history), empty)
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
}
