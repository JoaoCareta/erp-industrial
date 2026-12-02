package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.stock.api.MovementKind
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.util.UUID

@Tag("unit")
class StockDomainTest {
    private val unit = UUID.randomUUID()
    private val account = StockAccount(UUID.randomUUID(), "MAD", "Madeira", unit, "PL")
    private fun id() = UUID.randomUUID()
    private fun q(text: String) = Quantity.of(BigDecimal(text))
    private fun ledger(vararg entries: LedgerEntry, reserved: String = "0", unspent: String = "0") =
        MaterialLedger(account, entries.toList(), q(reserved)) { q(unspent) }

    @Test fun incomingPostingsRespectUnitOpeningAndReplay() {
        val opening = LedgerEntry(id(), MovementKind.opening, q("10"), null)
        assertEquals(q("10"), ledger().post(Posting.Incoming(id(), MovementKind.opening, q("10"), unit), unit))
        assertNull(ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.opening, q("10.000"), unit), unit))
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.opening, q("1"), unit), unit)
        }
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(id(), MovementKind.opening, q("1"), unit), unit)
        }
        assertThrows<DomainError.Conflict> { ledger().post(Posting.Incoming(id(), MovementKind.receipt, q("1"), unit), null) }
        assertThrows<DomainError.Invalid> { ledger().post(Posting.Incoming(id(), MovementKind.receipt, q("1"), id()), unit) }
    }

    @Test fun reversalIsUniqueAndKeepsAvailableAndInternalUnits() {
        val receipt = LedgerEntry(id(), MovementKind.receipt, q("10"), null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        assertEquals(-q("10"), ledger(receipt).post(reversal, unit))
        assertThrows<DomainError.Conflict> { ledger(receipt, reserved = "1").post(reversal, unit) }
        assertThrows<DomainError.Conflict> { ledger(receipt, unspent = "1").post(reversal, unit) }
        val done = LedgerEntry(reversal.request, MovementKind.reversal, -q("10"), receipt.requestId)
        assertNull(ledger(receipt, done).post(reversal, unit))
        assertThrows<DomainError.Conflict> { ledger(receipt, done).post(Posting.Reversal(id(), receipt.requestId), unit) }
        assertThrows<DomainError.NotFound> { ledger().post(Posting.Reversal(id(), id()), unit) }
        assertThrows<DomainError.Conflict> { ledger(done).post(Posting.Reversal(id(), done.requestId), unit) }
    }

    @Test fun assemblyAllocationFillsOldestAndReturnsNewestFirst() {
        val old = Separation(id(), 3, 0, false)
        val recent = Separation(id(), 5, 1, false)
        val cancelled = Separation(id(), 9, 0, true)
        assertEquals(mapOf(old.id to 3, recent.id to 2), allocateAssembly(listOf(cancelled, old, recent), emptyMap(), 5, 5))
        assertEquals(mapOf(recent.id to 0, old.id to 2), allocateAssembly(listOf(old, recent), mapOf(old.id to 3, recent.id to 2), 5, -3))
        assertEquals(emptyMap<UUID, Int>(), allocateAssembly(listOf(old), mapOf(old.id to 3), 3, 2))
    }

    @Test fun lotsAreConsumedFirstInFirstOut() {
        val first = InternalLot(id(), q("2"))
        val second = InternalLot(id(), q("5"))
        assertEquals(
            listOf(first.movement to q("2"), second.movement to q("1.5")),
            allocateLots(listOf(first, second), q("3.5")),
        )
    }
}
