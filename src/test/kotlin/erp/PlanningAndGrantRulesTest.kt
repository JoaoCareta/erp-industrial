package erp

import erp.access.domain.AuditAction
import erp.access.domain.OPERATIONS_ADMINISTRATION
import erp.access.domain.OperationalGrantDecision
import erp.planning.domain.KitPart
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEvent
import erp.planning.domain.PartLedger
import erp.planning.domain.PartMove
import erp.planning.domain.PartMoveKind
import erp.planning.domain.capacity
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Movimentos manuais de peças, capacidade de montagem e concessão operacional, sem banco. */
@Tag("unit")
class PlanningAndGrantRulesTest {
    private val part = UUID.randomUUID()

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun move(kind: PartMoveKind, quantity: Int, origin: UUID? = null, id: UUID = UUID.randomUUID()) =
        PartMove(id, part, kind, quantity, "Inventário", origin)

    private fun event(move: PartMove, physical: Int, reserved: Int) =
        PartEvent(move.id, part, move.kind, move.quantity, physical, reserved, move.reason, move.origin)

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
        assertEquals(0L, capacity(parts, mapOf(part to PartBalance(9, 1))).kits)
    }

    @Test fun operationalGrantsNeedAKnownActionAReasonAndAnEligibleTarget() {
        val catalog = listOf("orders.release", OPERATIONS_ADMINISTRATION)
        val request = UUID.randomUUID()
        val account = UUID.randomUUID()
        val grant = OperationalGrantDecision.decide(request, account, "orders.release", true, " Turno noite ", catalog, true)
        assertEquals("Turno noite", grant.reason.text)
        assertEquals(AuditAction.ACCESS_GRANT, grant.auditAction())
        assertEquals(AuditAction.ACCESS_REVOKE, grant.copy(enabled = false).auditAction())
        assertTrue(grant.sameAs(grant.copy(requestId = UUID.randomUUID())))
        assertFalse(grant.sameAs(grant.copy(enabled = false)))
        assertFalse(grant.sameAs(grant.copy(account = UUID.randomUUID())))
        assertFalse(grant.sameAs(grant.copy(action = "orders.close")))
        assertThrows<DomainError.Invalid> { OperationalGrantDecision.decide(request, account, "orders.close", true, "r", catalog, true) }
        assertThrows<DomainError.Invalid> {
            OperationalGrantDecision.decide(request, account, OPERATIONS_ADMINISTRATION, true, "r", catalog, true)
        }
        assertThrows<DomainError.Invalid> { OperationalGrantDecision.decide(request, account, "orders.release", true, " ", catalog, true) }
        assertThrows<DomainError.Forbidden> {
            OperationalGrantDecision.decide(request, account, "orders.release", true, "r", catalog, false)
        }
    }
}
