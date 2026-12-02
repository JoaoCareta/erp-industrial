package erp.stock.domain

import erp.shared.kernel.DomainError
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
    private fun ledger(vararg entries: LedgerEntry, reserved: String = "0", unspent: String = "0") =
        MaterialLedger(account, entries.toList(), reserved.toBigDecimal()) { unspent.toBigDecimal() }

    @Test fun incomingPostingsRespectUnitOpeningAndReplay() {
        val opening = LedgerEntry(id(), MovementKind.opening, BigDecimal.TEN, null)
        assertEquals(BigDecimal.TEN, ledger().post(Posting.Incoming(id(), MovementKind.opening, BigDecimal.TEN, unit), unit))
        assertNull(ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.opening, "10.000".toBigDecimal(), unit), unit))
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.opening, BigDecimal.ONE, unit), unit)
        }
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(id(), MovementKind.opening, BigDecimal.ONE, unit), unit)
        }
        assertThrows<DomainError.Conflict> { ledger().post(Posting.Incoming(id(), MovementKind.receipt, BigDecimal.ONE, unit), null) }
        assertThrows<DomainError.Invalid> { ledger().post(Posting.Incoming(id(), MovementKind.receipt, BigDecimal.ONE, id()), unit) }
    }

    @Test fun reversalIsUniqueAndKeepsAvailableAndInternalUnits() {
        val receipt = LedgerEntry(id(), MovementKind.receipt, BigDecimal.TEN, null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        assertEquals(BigDecimal.TEN.negate(), ledger(receipt).post(reversal, unit))
        assertThrows<DomainError.Conflict> { ledger(receipt, reserved = "1").post(reversal, unit) }
        assertThrows<DomainError.Conflict> { ledger(receipt, unspent = "1").post(reversal, unit) }
        val done = LedgerEntry(reversal.request, MovementKind.reversal, BigDecimal.TEN.negate(), receipt.requestId)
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
        val first = InternalLot(id(), "2".toBigDecimal())
        val second = InternalLot(id(), "5".toBigDecimal())
        assertEquals(
            listOf(first.movement to "2".toBigDecimal(), second.movement to "1.5".toBigDecimal()),
            allocateLots(listOf(first, second), "3.5".toBigDecimal()),
        )
    }
}
