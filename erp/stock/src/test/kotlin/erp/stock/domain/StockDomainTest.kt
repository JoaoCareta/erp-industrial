package erp.stock.domain

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.stock.api.KitBalance
import erp.stock.api.MovementKind
import erp.stock.api.ReservationLine
import erp.stock.api.Separation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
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
    private fun ledger(vararg entries: LedgerEntry, reserved: String = "0", unspent: String = "0") = MaterialLedger(
        account,
        entries.toList(),
        entries.fold(Quantity.ZERO) { sum, entry -> sum + entry.quantity },
        entries.size.toLong(),
        q(reserved),
    ) { q(unspent) }

    /** Volta ao 10/10, 9.4: o disponível é o físico que nenhuma reserva prende, contado no domínio e não no serviço. */
    @Test fun availableIsThePhysicalThatIsNotReserved() {
        assertEquals(q("7.5"), MaterialLedger.available(q("10"), q("2.5")))
        assertEquals(6L, KitBalance(opening = 10, produced = 0, sold = 3, disputed = 2, reserved = 4, returned = 3).unreserved)
    }

    /** Volta ao 10/10, 3.1: o saldo e o tamanho do extrato vêm do banco; os lançamentos, só os das chaves do pedido. */
    @Test fun theLedgerTrustsTheSummedBalanceAndAsksOnlyForThePostingKeys() {
        val receipt = LedgerEntry(id(), MovementKind.RECEIPT, q("10"), null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        assertEquals(setOf(reversal.request, receipt.requestId), reversal.keys())
        assertEquals(setOf(receipt.requestId), Posting.Incoming(receipt.requestId, MovementKind.RECEIPT, q("1"), unit).keys())
        val summed = { physical: String, movements: Long ->
            MaterialLedger(account, listOf(receipt), q(physical), movements, q("0")) { q("0") }
        }
        assertEquals(-q("10"), summed("10", 1).post(reversal, unit))
        assertEquals("Saldo disponível insuficiente", assertThrows<DomainError.Conflict> { summed("4", 3).post(reversal, unit) }.message)
        val opening = Posting.Incoming(id(), MovementKind.OPENING, q("1"), unit)
        assertEquals(q("1"), MaterialLedger(account, emptyList(), q("0"), 0, q("0")) { q("0") }.post(opening, unit))
        assertThrows<DomainError.Conflict> { MaterialLedger(account, emptyList(), q("0"), 2, q("0")) { q("0") }.post(opening, unit) }
    }

    /** Volta ao 10/10, 2.3: a baixa de acabados que não achou saldo no banco vira recusa, e a que gravou passa. */
    @Test fun finishedDebitsThatFoundNoBalanceAreConflicts() {
        FinishedDebit.cancelled(true)
        FinishedDebit.returned(true)
        FinishedDebit.withdrawn(true)
        FinishedDebit.settled(true)
        assertEquals("Saldo de acabados insuficiente", assertThrows<DomainError.Conflict> { FinishedDebit.withdrawn(false) }.message)
        assertEquals(
            "Saldo físico comprometido pelas vendas",
            assertThrows<DomainError.Conflict> { FinishedDebit.settled(false) }.message,
        )
        assertEquals(
            "A reserva de kits é menor que a venda cancelada",
            assertThrows<DomainError.Conflict> { FinishedDebit.cancelled(false) }.message,
        )
        assertEquals("A devolução passa dos kits vendidos", assertThrows<DomainError.Conflict> { FinishedDebit.returned(false) }.message)
    }

    /** Volta ao 10/10, 4.5: a correção do inventário inicial não tira kits comprometidos e só vale depois do registro. */
    @Test fun theOpeningCorrectionKeepsWhatSalesAndRecountsHold() {
        // Físico 10 - 3 + 1 = 8 com abertura 10; reservado 4 e disputado 2 pedem ao menos abertura 8.
        val current = KitBalance(opening = 10, produced = 0, sold = 3, disputed = 2, reserved = 4, returned = 1)
        FinishedOpening.requireCorrectable(current, 8)
        assertEquals(
            "As vendas já comprometem mais kits do que a correção deixa",
            assertThrows<DomainError.Conflict> { FinishedOpening.requireCorrectable(current, 7) }.message,
        )
        FinishedOpening.corrected(true)
        assertEquals(
            "Registre o inventário inicial antes de corrigi-lo",
            assertThrows<DomainError.Conflict> { FinishedOpening.corrected(false) }.message,
        )
    }

    @Test fun incomingPostingsRespectUnitOpeningAndReplay() {
        val opening = LedgerEntry(id(), MovementKind.OPENING, q("10"), null)
        assertEquals(q("10"), ledger().post(Posting.Incoming(id(), MovementKind.OPENING, q("10"), unit), unit))
        assertNull(ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.OPENING, q("10.000"), unit), unit))
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(opening.requestId, MovementKind.OPENING, q("1"), unit), unit)
        }
        assertThrows<DomainError.Conflict> {
            ledger(opening).post(Posting.Incoming(id(), MovementKind.OPENING, q("1"), unit), unit)
        }
        assertThrows<DomainError.Conflict> { ledger().post(Posting.Incoming(id(), MovementKind.RECEIPT, q("1"), unit), null) }
        assertThrows<DomainError.Invalid> { ledger().post(Posting.Incoming(id(), MovementKind.RECEIPT, q("1"), id()), unit) }
        // Só abertura e entrada são lançamentos de entrada.
        assertThrows<IllegalArgumentException> { Posting.Incoming(id(), MovementKind.REVERSAL, q("1"), unit) }
    }

    @Test fun reversalIsUniqueAndKeepsAvailableAndInternalUnits() {
        val receipt = LedgerEntry(id(), MovementKind.RECEIPT, q("10"), null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        assertEquals(-q("10"), ledger(receipt).post(reversal, unit))
        assertThrows<DomainError.Conflict> { ledger(receipt, reserved = "1").post(reversal, unit) }
        assertThrows<DomainError.Conflict> { ledger(receipt, unspent = "1").post(reversal, unit) }
        val done = LedgerEntry(reversal.request, MovementKind.REVERSAL, -q("10"), receipt.requestId)
        assertNull(ledger(receipt, done).post(reversal, unit))
        // A chave repetida só é repetição se for o mesmo estorno, da mesma origem.
        assertThrows<DomainError.Conflict> { ledger(receipt, done).post(Posting.Reversal(reversal.request, id()), unit) }
        assertThrows<DomainError.Conflict> { ledger(receipt).post(Posting.Reversal(receipt.requestId, receipt.requestId), unit) }
        assertThrows<DomainError.Conflict> { ledger(receipt, done).post(Posting.Reversal(id(), receipt.requestId), unit) }
        // Com saldo de outra entrada, só a regra "já estornado" recusa o segundo estorno.
        val more = LedgerEntry(id(), MovementKind.RECEIPT, q("20"), null)
        assertThrows<DomainError.Conflict> { ledger(receipt, done, more).post(Posting.Reversal(id(), receipt.requestId), unit) }
        assertEquals(-q("20"), ledger(receipt, done, more).post(Posting.Reversal(id(), more.requestId), unit))
        requireLedgerQuantity(BigDecimal.ONE)
        assertThrows<DomainError.Conflict> { requireLedgerQuantity(BigDecimal.ZERO) }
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
        // Consumo atendido: as entradas seguintes ficam intactas.
        assertEquals(listOf(first.movement to q("2")), allocateLots(listOf(first, second), q("2")))
        assertEquals(emptyList<Pair<UUID, Quantity>>(), allocateLots(listOf(first), Quantity.ZERO))
    }

    @Test fun stockListKeepsTheBalanceUnitButShowsTheCurrentName() {
        val material = id()
        val (plate, box) = id() to id()
        val renamed = StockAccount(material, "12345", "Subproduto", box, "CX")
        val stored = StockAccount(material, "MP-001", "MDF Cru", plate, "PL")
        val listed = listedAccounts(mapOf(material to renamed), mapOf(material to stored)).single()
        assertEquals(StockAccount(material, "12345", "Subproduto", plate, "PL"), listed)
        val removed = listedAccounts(emptyMap(), mapOf(material to stored)).single()
        assertEquals(stored, removed)
    }

    @Test fun openingCostKeepsCentsAndSkipsTheValueAlreadyStored() {
        assertEquals(Money.of("35.9".toBigDecimal()), OpeningCost.change(null, "35.9"))
        assertEquals(Money.of("36".toBigDecimal()), OpeningCost.change("35.90".toBigDecimal(), "36"))
        assertEquals(Money.ZERO, OpeningCost.change(null, "0"))
        assertNull(OpeningCost.change("35.90".toBigDecimal(), "35.9"))
        for (text in listOf("35.901", "-1", "", "1e3", "1000000000.01")) {
            assertEquals(OpeningCost.INVALID, assertThrows<DomainError.Invalid>(text) { OpeningCost.change(null, text) }.message)
        }
    }

    /** Volta ao 10/10, 4.10: só quem vê o custo do estoque na fábrica inteira informa o custo de abertura. */
    @Test fun theOpeningCostNeedsTheStockCostField() {
        fun scope(legacy: Boolean, costs: Boolean) =
            RecordScope(GroupId("g"), true, emptySet(), legacy) { field, _ -> costs && field == Permission.STOCK_COSTS.key }
        val seen = scope(legacy = false, costs = true)
        assertSame(seen, OpeningCost.requireVisible(seen))
        val legacy = scope(legacy = true, costs = false)
        assertSame(legacy, OpeningCost.requireVisible(legacy))
        assertThrows<DomainError.Forbidden> { OpeningCost.requireVisible(scope(legacy = false, costs = false)) }
    }

    /** Volta ao 10/10, 3.13: a reserva confere todas as linhas com as contas e saldos lidos de uma vez, na ordem dos materiais. */
    @Test fun aReservationChecksEveryLineAgainstTheAccountsReadAtOnce() {
        val (first, second) = listOf(id(), id()).sorted()
        val accounts = mapOf(first to ReservableAccount(unit, BigDecimal("10")), second to ReservableAccount(unit, BigDecimal("3")))
        val lines = listOf(ReservationLine(second, unit, BigDecimal("3")), ReservationLine(first, unit, BigDecimal("4")))
        assertEquals(listOf(first, second), reservable(lines, accounts).map { it.materialId })
        fun refused(vararg asked: ReservationLine) = assertThrows<DomainError.Conflict> { reservable(asked.toList(), accounts) }.message
        assertEquals("Material sem saldo nesta fábrica", refused(ReservationLine(id(), unit, BigDecimal.ONE)))
        assertEquals("A unidade de medida da ficha difere da unidade do estoque", refused(ReservationLine(first, id(), BigDecimal.ONE)))
        assertEquals("Saldo disponível insuficiente para a reserva", refused(ReservationLine(second, unit, BigDecimal("3.000001"))))
        assertEquals(
            "Saldo disponível insuficiente para a reserva",
            refused(ReservationLine(first, unit, BigDecimal("6")), ReservationLine(first, unit, BigDecimal("5"))),
        )
    }

    /** Volta ao 10/10, 4.10: as baixas condicionais e as contas ausentes viram recusas no domínio. */
    @Test fun conditionalDebitsAndMissingAccountsAreRefusedInTheDomain() {
        fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block).message
        FinishedDebit.reserved(true)
        FinishedDebit.dispatched(true)
        assertEquals("Saldo de acabados insuficiente", conflict { FinishedDebit.reserved(false) })
        assertEquals("Saldo físico comprometido pela recontagem", conflict { FinishedDebit.dispatched(false) })
        FinishedOpening.registered(true) { error("não consulta") }
        FinishedOpening.registered(false) { true }
        assertEquals("Inventário inicial já registrado", conflict { FinishedOpening.registered(false) { false } })
        requireAccount(account)
        assertEquals("Material sem saldo nesta fábrica", conflict { requireAccount(null) })
        requireReservedConsumed(true)
        assertEquals("Saldo reservado insuficiente para esta OS", conflict { requireReservedConsumed(false) })
        requireFreeKey(false)
        assertEquals("Chave já utilizada para outro material", conflict { requireFreeKey(true) })
        account.requireUnit(unit)
        assertEquals("A unidade de estoque difere da unidade da ficha publicada", conflict { account.requireUnit(id()) })
    }

    /** Sem conta não há estoque a valorizar; sem conta e fora do cadastro do grupo, o material é ausente. */
    @Test fun theOpeningCostNeedsAnAccount() {
        OpeningCost.requireOpened(account) { error("não consulta") }
        val missing = assertThrows<DomainError.Conflict> { OpeningCost.requireOpened(null) { true } }
        assertEquals("Registre o inventário inicial antes de informar o custo", missing.message)
        assertEquals("Material ausente", assertThrows<DomainError.NotFound> { OpeningCost.requireOpened(null) { false } }.message)
        assertEquals("sem custo -> 1.50", OpeningCost.audited(null, Money.of(BigDecimal("1.5"))))
        assertEquals("1.20 -> 1.50", OpeningCost.audited(BigDecimal("1.2"), Money.of(BigDecimal("1.5"))))
    }
}
