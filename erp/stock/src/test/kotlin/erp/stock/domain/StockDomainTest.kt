package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.stock.api.KitBalance
import erp.stock.api.Movement
import erp.stock.api.MovementKind
import erp.stock.api.PriceInUse
import erp.stock.api.PriceSource
import erp.stock.api.PurchaseOrigin
import erp.stock.api.Separation
import erp.stock.api.production.ReservationLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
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
        // Terceiro dia, T1-15: o estorno pedido por Compras não vai ao histórico pelo Estoque; a entrada nunca vai.
        assertEquals(receipt.requestId, reversal.auditedSource())
        assertNull(reversal.copy(audited = false).auditedSource())
        assertNull(Posting.Incoming(receipt.requestId, MovementKind.RECEIPT, q("1"), unit).auditedSource())
        assertEquals(setOf(receipt.requestId), Posting.Incoming(receipt.requestId, MovementKind.RECEIPT, q("1"), unit).keys())
        val summed = { physical: String, movements: Long ->
            MaterialLedger(account, listOf(receipt), q(physical), movements, q("0")) { q("0") }
        }
        assertEquals(-q("10"), summed("10", 1).post(reversal, unit))
        assertEquals(
            "Não dá para estornar 10 PL: o disponível é 4 PL",
            assertThrows<DomainError.Conflict> { summed("4", 3).post(reversal, unit) }.message,
        )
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
            "A reserva de unidades é menor que a venda cancelada",
            assertThrows<DomainError.Conflict> { FinishedDebit.cancelled(false) }.message,
        )
        assertEquals(
            "A devolução passa das unidades vendidas",
            assertThrows<DomainError.Conflict> { FinishedDebit.returned(false) }.message,
        )
    }

    /**
     * Volta ao 10/10, 4.5: a correção do inventário inicial não tira kits comprometidos e só vale depois do registro; a
     * recusa diz o mínimo (Dia na fábrica, R1-08).
     */
    @Test fun theOpeningCorrectionKeepsWhatSalesAndRecountsHold() {
        // Físico 10 - 3 + 1 = 8 com abertura 10; reservado 4 e disputado 2 pedem ao menos abertura 8.
        val current = KitBalance(opening = 10, produced = 0, sold = 3, disputed = 2, reserved = 4, returned = 1)
        FinishedOpening.requireCorrectable(current, 8)
        assertEquals(
            "As vendas já comprometem 8 unidades: o saldo inicial correto é de no mínimo 8",
            assertThrows<DomainError.Conflict> { FinishedOpening.requireCorrectable(current, 7) }.message,
        )
        assertEquals(
            "As vendas já comprometem 1 unidade: o saldo inicial correto é de no mínimo 1",
            assertThrows<DomainError.Conflict> {
                FinishedOpening.requireCorrectable(KitBalance(opening = 5, produced = 0, sold = 0, reserved = 1), 0)
            }.message,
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
        val renamed = StockAccount(material, "12345", "Produto intermediário", box, "CX")
        val stored = StockAccount(material, "MP-001", "MDF Cru", plate, "PL")
        val listed = listedAccounts(mapOf(material to renamed), mapOf(material to stored)).single()
        assertEquals(StockAccount(material, "12345", "Produto intermediário", plate, "PL"), listed)
        val removed = listedAccounts(emptyMap(), mapOf(material to stored)).single()
        assertEquals(stored, removed)
    }

    private fun line(material: UUID, quantity: String, unitId: UUID = unit, name: String = "Placa branca pintada") =
        ReservationLine(material, unitId, q(quantity), name, "PL")

    /**
     * Volta ao 10/10, 3.13: a reserva confere todas as linhas com as contas e saldos lidos de uma vez, na ordem dos materiais.
     * Composição, 5.1: a recusa diz o que falta de cada material, e o material sem conta na fábrica falta inteiro.
     */
    @Test fun aReservationChecksEveryLineAgainstTheAccountsReadAtOnce() {
        val (first, second) = listOf(id(), id()).sorted()
        val accounts = mapOf(first to ReservableAccount(unit, BigDecimal("10")), second to ReservableAccount(unit, BigDecimal("3")))
        val lines = listOf(line(second, "3"), line(first, "4"))
        assertEquals(listOf(first, second), reservable(lines, accounts).map { it.materialId })
        fun refused(vararg asked: ReservationLine) = assertThrows<DomainError.Conflict> { reservable(asked.toList(), accounts) }.message
        // A recusa concorda com o que falta: uma linha de 1 fica no singular.
        assertEquals("Falta 1 PL de Caixa para reservar", refused(line(id(), "1", name = "Caixa")))
        assertEquals("A unidade de medida da ficha difere da unidade do estoque", refused(line(first, "1", unitId = id())))
        assertEquals("Faltam 0,000001 PL de Placa branca pintada para reservar", refused(line(second, "3.000001")))
        assertEquals("Falta 1 PL de Placa branca pintada para reservar", refused(line(first, "6"), line(first, "5")))
        assertEquals(
            "Faltam 4 PL de Placa branca pintada e 2 PL de Caixa para reservar",
            refused(line(second, "7"), line(first, "12", name = "Caixa")),
        )
    }

    /**
     * Dia na fábrica, A2-12: a recusa lista o que falta como a faixa "Faltam materiais", na ordem da OS e uma vez por material
     * (as linhas do mesmo material somadas), separado por vírgula e o último por "e"; nunca "a e b e c".
     */
    @Test fun theRefusalListsTheShortagesOncePerMaterialInTheOrderOfTheOrder() {
        val (first, second, third) = listOf(id(), id(), id()).sorted()
        val lines = listOf(line(third, "16", name = "Lixa"), line(first, "6"), line(third, "4", name = "Lixa"))
        val refusal = assertThrows<DomainError.Conflict> { reservable(lines + line(second, "20", name = "Manual"), emptyMap()) }.message
        assertEquals("Faltam 20 PL de Lixa, 6 PL de Placa branca pintada e 20 PL de Manual para reservar", refusal)
    }

    /**
     * Composição, 5.5a: "Liberar mesmo assim" reserva de cada material o menor entre o pedido e o livre, contando o que as
     * linhas anteriores do mesmo material tomaram; a linha sem saldo, ou sem conta, fica de fora. A unidade continua conferida.
     */
    @Test fun aPartialReservationTakesWhatIsFree() {
        val (first, second) = listOf(id(), id()).sorted()
        val accounts = mapOf(first to ReservableAccount(unit, BigDecimal("10")), second to ReservableAccount(unit, BigDecimal("6")))
        fun taken(vararg asked: ReservationLine) =
            reservable(asked.toList(), accounts, partial = true).map { it.materialId to "${it.quantity}" }
        assertEquals(listOf(first to "4", second to "6"), taken(line(second, "10"), line(first, "4")))
        assertEquals(listOf(first to "6", first to "4"), taken(line(first, "6"), line(first, "5"), line(first, "1")))
        assertEquals(listOf(second to "6"), taken(line(id(), "3"), line(second, "6")))
        assertEquals(listOf(second to "0.5"), taken(line(second, "0.5")))
        val wrongUnit = assertThrows<DomainError.Conflict> { reservable(listOf(line(first, "1", unitId = id())), accounts, partial = true) }
        assertEquals("A unidade de medida da ficha difere da unidade do estoque", wrongUnit.message)
        val tooPrecise = assertThrows<DomainError.Conflict> { reservable(listOf(line(first, "0.0000001")), accounts, partial = true) }
        assertEquals("Informe uma quantidade positiva com até 12 dígitos inteiros e seis casas decimais", tooPrecise.message)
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
        requireFreeKey(false)
        assertEquals("Chave já utilizada para outro material", conflict { requireFreeKey(true) })
        account.requireUnit(unit)
        assertEquals("A unidade de estoque difere da unidade da ficha publicada", conflict { account.requireUnit(id()) })
    }

    private fun draw(quantity: String, reservedLeft: String, freeBefore: String) =
        ConsumptionDraw.of(BigDecimal(quantity), BigDecimal(reservedLeft), BigDecimal(freeBefore)).let {
            listOf(it.fromReserve, it.fromFree, it.beyondFree).map(BigDecimal::toPlainString)
        }

    /** Economia: a baixa sai da reserva da OS, depois do livre, e o que passar dos dois deixa o estoque negativo, sem recusa. */
    @Test fun consumptionTakesTheReserveFirstThenTheFree() {
        assertEquals(listOf("6", "3", "1"), draw("10", "6", "3"))
        assertEquals(listOf("4", "0", "0"), draw("4", "6", "3"))
        assertEquals(listOf("0", "0", "5"), draw("5", "0", "-2"))
        assertEquals(BigDecimal("9"), ConsumptionDraw.of(BigDecimal("10"), BigDecimal("6"), BigDecimal("3")).reserved)
    }

    /** Economia: a entrada é aceita com o material negativo; o estorno de entrada continua sem deixar o livre negativo. */
    @Test fun receiptIsAcceptedWhileTheMaterialIsNegative() {
        val negative = MaterialLedger(account, emptyList(), q("-5"), 3, q("0")) { q("0") }
        assertEquals(q("2"), negative.post(Posting.Incoming(id(), MovementKind.RECEIPT, q("2"), unit), unit))
        val receipt = LedgerEntry(id(), MovementKind.RECEIPT, q("2"), null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        val refused = MaterialLedger(account, listOf(receipt), q("-3"), 4, q("0")) { q("0") }
        assertEquals(
            "Não dá para estornar 2 PL: o disponível é -3 PL",
            assertThrows<DomainError.Conflict> { refused.post(reversal, unit) }.message,
        )
    }

    /** Dia na fábrica, A1-23: a entrada que veio de uma compra se estorna em Compras, que desfaz a compra junto. */
    @Test fun aPurchaseEntryIsReversedOnlyInPurchasing() {
        requireManualEntry(purchased = false)
        assertEquals(
            "Esta entrada veio de uma compra: estorne a compra em Compras",
            assertThrows<DomainError.Conflict> { requireManualEntry(purchased = true) }.message,
        )
    }

    /**
     * Dia na fábrica, A1-25: o estorno recusado pela reserva diz quanto se pediu, quanto está reservado e para qual OS, e o
     * disponível; a OS que a Produção não numerou fica fora da lista, e as OS vão em ordem (R1-06).
     */
    @Test fun aReversalRefusedByTheReserveSaysWhatIsHeldAndForWhichOrder() {
        val receipt = LedgerEntry(id(), MovementKind.RECEIPT, q("200"), null)
        val reversal = Posting.Reversal(id(), receipt.requestId)
        val refusal = { reserved: String, holders: List<Holding> ->
            val ledger = MaterialLedger(account, listOf(receipt), q("200"), 1, q(reserved), { holders }) { q("0") }
            assertThrows<DomainError.Conflict> { ledger.post(reversal, unit) }.message
        }
        assertEquals(
            "Não dá para estornar 200 PL: 20 PL estão reservadas para a OS-0001 (disponível: 180 PL)",
            refusal("20", listOf(Holding(1, q("20")))),
        )
        assertEquals(
            "Não dá para estornar 200 PL: 30,5 PL estão reservadas para as OS-0001 e OS-0012 (disponível: 169,5 PL)",
            refusal("30.5", listOf(Holding(1, q("20")), Holding(12, q("10.5")), Holding(null, q("0")))),
        )
        assertEquals(
            "Não dá para estornar 200 PL: 1 PL está reservada para a OS-0007 (disponível: 199 PL)",
            refusal("1", listOf(Holding(7, q("1")), Holding(null, q("0")))),
        )
        assertEquals("Não dá para estornar 200 PL: 1 PL está reservada (disponível: 199 PL)", refusal("1", emptyList()))
        // Dia na fábrica, R1-06: as OS vão em ordem, com vírgula e "e" só antes da última.
        assertEquals(
            "Não dá para estornar 200 PL: 21 PL estão reservadas para as OS-0001, OS-0003 e OS-0005 (disponível: 179 PL)",
            refusal("21", listOf(Holding(5, q("7")), Holding(1, q("7")), Holding(3, q("7")))),
        )
    }

    /**
     * Economia: enquanto o livre de um material estiver negativo, uma nova reserva dele é recusada, e a recusa diz qual material
     * e quanto (o manual, 13.2); o material com livre não entra nela.
     */
    @Test fun reservationIsRefusedWhileTheFreeIsNegative() {
        val material = id()
        val sandpaper = id()
        val free = id()
        val accounts = mapOf(
            material to ReservableAccount(unit, BigDecimal("-1")),
            sandpaper to ReservableAccount(unit, BigDecimal("-0.1")),
            free to ReservableAccount(unit, BigDecimal("5")),
        )
        val lines = listOf(line(material, "1"), line(material, "2"), line(sandpaper, "1", name = "Lixa"), line(free, "1", name = "Saco"))
        val refused = assertThrows<DomainError.Conflict> { reservable(lines, accounts) }
        val named = "Placa branca pintada (-1 PL) e Lixa (-0,1 PL)"
        assertEquals("Estoque negativo de $named: dê entrada do material antes de reservar", refused.message)
        val glue = id()
        val three = assertThrows<DomainError.Conflict> {
            reservable(lines + line(glue, "1", name = "Cola"), accounts + (glue to ReservableAccount(unit, BigDecimal("-3"))))
        }
        assertEquals(
            "Estoque negativo de Placa branca pintada (-1 PL), Lixa (-0,1 PL) e Cola (-3 PL): dê entrada do material antes de reservar",
            three.message,
        )
        // "Liberar mesmo assim" não recusa: o material negativo só fica de fora da reserva.
        val negative = mapOf(material to ReservableAccount(unit, BigDecimal("-1")))
        assertEquals(emptyList<ReservationLine>(), reservable(listOf(line(material, "1")), negative, partial = true))
    }

    /** Dia na fábrica, R1-04: o estorno de uma compra traz a compra da entrada que desfaz, como a própria entrada. */
    @Test fun aPurchaseReversalNamesThePurchaseOfTheEntryItUndoes() {
        fun movement(kind: MovementKind, source: Movement? = null) =
            Movement(UUID.randomUUID(), q("1"), Instant.EPOCH, kind, source?.requestId, null, null, sourceKind = source?.kind)
        val entry = movement(MovementKind.RECEIPT)
        val manual = movement(MovementKind.RECEIPT)
        val elsewhere = movement(MovementKind.RECEIPT)
        val page = listOf(
            entry,
            manual,
            movement(MovementKind.REVERSAL, entry),
            movement(MovementKind.REVERSAL, elsewhere),
            movement(MovementKind.REVERSAL, movement(MovementKind.OPENING)),
        )
        assertEquals(setOf(entry.requestId, manual.requestId, elsewhere.requestId), purchasedEntries(page))
        val bought = PurchaseOrigin(UUID.randomUUID(), "Madeireira", LocalDate.parse("2026-12-11"))
        val other = bought.copy(id = UUID.randomUUID())
        val shown = page.withPurchases(mapOf(entry.requestId to bought, elsewhere.requestId to other))
        assertEquals(listOf(bought, null, null, null, null), shown.map { it.purchase })
        assertEquals(listOf(null, null, bought, other, null), shown.map { it.sourcePurchase })
    }

    /** Preço total, 11/12/2026: o físico ao preço em uso, em centavos; sem preço ou com o custo calculado, nenhum valor. */
    @Test fun theStockValueIsThePhysicalAtThePriceInUse() {
        val typed = PriceInUse(Money.of(BigDecimal("117.10")), PriceSource.TYPED, LocalDate.parse("2026-12-10"))
        assertEquals(Money.of(BigDecimal("351.30")), StockValue.of(q("3"), typed))
        assertEquals(Money.of(BigDecimal("58.55")), StockValue.of(q("0.5"), typed))
        assertEquals(Money.ZERO, StockValue.of(Quantity.ZERO, typed))
        assertNull(StockValue.of(q("3"), PriceInUse.CALCULATED))
        assertNull(StockValue.of(q("3"), null))
    }

    /** Auditoria de UI: a lista mostra o saldo de cada material, e o que nunca foi lançado não se confunde com o saldo zerado. */
    @Test fun theListedTotalsSeparateNeverCountedFromZero() {
        assertEquals(q("7.5"), MaterialTotals(q("10"), q("2.5"), opened = true).available)
        assertEquals(q("-3"), MaterialTotals(q("0"), q("3"), opened = false).available)
        assertEquals(MaterialTotals(q("0"), q("0"), opened = false), MaterialTotals.UNMOVED)
    }
}
