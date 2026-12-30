package erp.stock.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.stock.api.KitBalance
import erp.stock.api.planning.PartBalance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** O ajuste do estoque (ADR 0055): do físico que a tela mostrava ao contado, nos saldos de material, de peça e de produto. */
@Tag("unit")
class StockAdjustmentRulesTest {
    private val unit = UUID(0, 1)
    private val material = StockAccount(UUID(0, 2), "MDF", "Chapa de MDF", unit, "PL")
    private val part = UUID(0, 3)

    private fun q(text: String) = Quantity.of(text.toBigDecimal())
    private fun cost(text: String) = UnitCost.of(text.toBigDecimal())
    private fun conflict(message: String, action: () -> Unit) =
        assertEquals(message, assertThrows<DomainError.Conflict> { action() }.message)

    private fun ledger(physical: String, reserved: String = "0", entries: List<LedgerEntry> = emptyList()) =
        MaterialLedger(material, entries, q(physical), true, q(reserved)) { q("0") }

    private fun counted(current: String, target: String, of: UUID = unit) =
        Posting.Adjustment(UUID(1, 1), StockTarget(q(current), q(target)), of)

    @Test fun theTargetDiffersFromTheCurrentAndTheCurrentIsTheOneSeen() {
        assertEquals(
            "Informe um valor diferente do estoque atual",
            assertThrows<DomainError.Invalid> { StockTarget(q("3"), q("3.00")) }.message,
        )
        StockTarget(5L, 7L).requireSeen(5L)
        conflict("O estoque atual mudou: confira o valor e ajuste de novo") { StockTarget(5L, 7L).requireSeen(6L) }
    }

    /** Para mais, para menos, do negativo ao positivo e abaixo do reservado: lança a diferença, sem conferir o disponível. */
    @Test fun aMaterialMovesByTheDifference() {
        assertEquals(q("42"), ledger("-12").post(counted("-12", "30"), unit))
        assertEquals(-q("5"), ledger("30", reserved = "28").post(counted("30", "25"), unit))
        assertEquals(q("1.503704"), ledger("0.996296").post(counted("0.996296", "2.5"), unit))
        conflict("O estoque atual mudou: confira o valor e ajuste de novo") { ledger("9").post(counted("10", "12"), unit) }
        assertEquals(
            "Unidade de medida incompatível",
            assertThrows<DomainError.Invalid> { ledger("10").post(counted("10", "12", UUID(9, 9)), unit) }.message,
        )
    }

    /** A mesma chave não lança outra vez, mesmo com o saldo já mudado; com outra diferença, ou de outro tipo, é recusada. */
    @Test fun aRepeatedMaterialAdjustmentPostsNothing() {
        val adjustment = counted("10", "12")
        assertEquals(setOf(adjustment.request), adjustment.keys())
        val stored = LedgerEntry(adjustment.request, MovementKind.ADJUSTMENT, q("2"), null)
        assertNull(ledger("40", entries = listOf(stored)).post(adjustment, unit))
        val reused = listOf(stored.copy(quantity = q("3")), stored.copy(kind = MovementKind.RECEIPT))
        for (entry in reused) assertThrows<DomainError.Conflict> { ledger("40", entries = listOf(entry)).post(adjustment, unit) }
        assertThrows<DomainError.Conflict> {
            ledger("40", entries = listOf(stored)).post(adjustment.copy(unit = UUID(9, 9)), unit)
        }
    }

    @Test fun aMaterialAdjustmentTellsFromHowMuchToHowMuch() {
        val adjustment = counted("-12", "30")
        assertEquals(AuditedPosting(adjustment.request, "Chapa de MDF: de -12 PL para 30 PL"), adjustment.audited(material, q("42")))
        assertEquals(MovementKind.ADJUSTMENT, adjustment.kind)
        assertEquals(MovementKind.REVERSAL, Posting.Reversal(UUID(1, 2), UUID(1, 3)).kind)
    }

    private fun adjustment(current: Long, target: Long, stage: String? = null, id: UUID = UUID(2, 1)) =
        PartAdjustment(id, part, stage, StockTarget(current, target))

    private fun parts(vararg events: PartEvent) = ledgerOf(events.toList())

    private fun opening(quantity: Int, stage: String?, average: UnitCost?) =
        PartEvent(UUID(3, quantity.toLong()), part, PartMoveKind.OPENING, quantity, quantity, 0, "Contagem", null, stage, average = average)

    /** O ajuste grava a diferença com o sinal, diz de quanto para quanto e mantém o custo médio. */
    @Test fun aPartMovesByTheDifferenceAndKeepsItsAverageCost() {
        val ledger = parts(opening(40, null, cost("2.5")))
        val (down, isNew) = ledger.adjust(adjustment(40, 25), emptyList(), 40)
        assertTrue(isNew)
        assertEquals(listOf(15, -15, 0), listOf(down.quantity, down.physical, down.reserved))
        assertEquals(listOf(PartMoveKind.ADJUST, "De 40 para 25"), listOf(down.kind, down.reason))
        assertEquals(listOf(null, cost("2.5")), listOf(down.stage, down.average))
        val up = ledger.adjust(adjustment(40, 41), emptyList(), 40).first
        assertEquals(listOf(1, 1), listOf(up.quantity, up.physical))
        assertEquals(cost("2.5"), up.average)
        conflict("O estoque atual mudou: confira o valor e ajuste de novo") { ledger.adjust(adjustment(40, 25), emptyList(), 39) }
        // A peça que nunca teve custo volta sem custo inventado.
        assertNull(parts().adjust(adjustment(-3, 5), emptyList(), -3).first.average)
    }

    /** O médio é o de antes também com as concluídas em OS, que não estão nos movimentos, e indo a zero e voltando. */
    @Test fun aPartAdjustmentNeverChangesTheAverageCost() {
        val ledger = parts(opening(10, null, cost("2.5")))
        assertEquals(cost("2.5"), ledger.adjust(adjustment(40, 25), emptyList(), 40).first.average)
        val zero = ledger.adjust(adjustment(40, 0), emptyList(), 40).first
        assertEquals(cost("2.5"), zero.average)
        val back = adjustment(0, 40, id = UUID(2, 2))
        assertEquals(cost("2.5"), (ledger + zero).adjust(back, emptyList(), 0).first.average)
    }

    /**
     * Com as concluídas em OS fora dos movimentos, o ajuste leva a soma deles abaixo de zero com peças no estoque: o lançamento
     * seguinte sem custo mantém o médio, e o que traz custo o recalcula. A peça nunca ajustada segue a conta de sempre.
     */
    @Test fun afterAnAdjustmentAMoveWithoutCostKeepsTheAverage() {
        fun move(kind: PartMoveKind, quantity: Int, unitCost: UnitCost? = null) =
            PartMove(UUID(8, kind.ordinal.toLong()), part, kind, quantity, "Contagem", null, unitCost = unitCost)
        val opened = parts(opening(10, null, cost("2.5")))
        val adjusted = opened + opened.adjust(adjustment(40, 25), emptyList(), 40).first
        for (kind in listOf(PartMoveKind.LOSS, PartMoveKind.LEFTOVER, PartMoveKind.GIVE_BACK)) {
            assertEquals(cost("2.5"), adjusted.move(move(kind, 1), PartBalance(25)).first.average)
        }
        val lost = adjusted + adjusted.move(move(PartMoveKind.LOSS, 1), PartBalance(25)).first
        assertEquals(cost("2.5"), lost.move(move(PartMoveKind.ASSEMBLY, 1), PartBalance(24)).first.average)
        assertEquals(cost("4"), adjusted.move(move(PartMoveKind.GIVE_BACK, 1, cost("4")), PartBalance(25)).first.average)
        val source = opening(10, null, cost("2.5")).copy(unitCost = cost("2.5"))
        val valued = parts(source, opened.adjust(adjustment(40, 25), emptyList(), 40).first)
        val undo = PartMove(UUID(8, 99), part, PartMoveKind.REVERSAL, 10, "Contagem", source.id)
        assertNull(valued.move(undo, PartBalance(25)).first.average)

        val given = opened + opened.move(move(PartMoveKind.LOSS, 12), PartBalance(40)).first
        val back = given + given.move(move(PartMoveKind.GIVE_BACK, 1, cost("4")), PartBalance(28)).first
        assertEquals(cost("4"), back.average(part, null))
        assertNull(back.move(move(PartMoveKind.ASSEMBLY, 1), PartBalance(29)).first.average)
    }

    /** Com as livres negativas, o que devolve às livres ou não mexe nelas vale; o que tira delas continua recusado. */
    @Test fun negativeFreePartsOnlyStopWhatTakesFromThem() {
        fun event(kind: PartMoveKind, quantity: Int, physical: Int, reserved: Int) =
            PartEvent(UUID(6, kind.ordinal.toLong()), part, kind, quantity, physical, reserved, "Contagem", null)
        fun move(kind: PartMoveKind, quantity: Int, origin: UUID? = null) = PartMove(UUID(7, 1), part, kind, quantity, "Contagem", origin)
        val loss = event(PartMoveKind.LOSS, 3, -3, 0)
        val ledger = parts(event(PartMoveKind.RESERVE, 8, 0, 8), loss)
        val none = PartBalance(0, 8)
        assertEquals(-5, ledger.move(move(PartMoveKind.RELEASE, 5), none).first.reserved)
        assertEquals(3, ledger.move(move(PartMoveKind.REVERSAL, 3, loss.id), none).first.physical)
        assertEquals(4, ledger.move(move(PartMoveKind.OPENING, 4), none).first.physical)
        val some = PartBalance(5, 8)
        assertEquals(-2, ledger.move(move(PartMoveKind.ASSEMBLE_RESERVED, 2), some).first.physical)
        conflict("Estoque insuficiente: 5 em estoque, 6 pedidas") { ledger.move(move(PartMoveKind.ASSEMBLE_RESERVED, 6), some) }
        for (kind in listOf(PartMoveKind.RESERVE, PartMoveKind.LOSS, PartMoveKind.ASSEMBLY)) {
            conflict("Saldo livre insuficiente: -3 livres, 1 pedida") { ledger.move(move(kind, 1), some) }
        }
    }

    @Test fun aPartAdjustmentHappensInAStageOfTheRouteOrInOneThatHasMoved() {
        val ledger = parts(opening(4, "Lixa", null))
        assertEquals("Corte", ledger.adjust(adjustment(0, 6, "Corte"), listOf("Corte"), 0).first.stage)
        assertEquals(-4, ledger.adjust(adjustment(4, 0, "Lixa"), listOf("Corte"), 4).first.physical)
        conflict("Etapa ausente no roteiro da peça") { ledger.adjust(adjustment(0, 6, "Pintura"), listOf("Corte"), 0) }
    }

    /** A repetição devolve o que está gravado, mesmo com o saldo já mudado; a chave com outros dados é recusada. */
    @Test fun aRepeatedPartAdjustmentRecordsNothing() {
        val request = adjustment(10, 12)
        val stored = parts().adjust(request, emptyList(), 10).first
        val ledger = parts(stored)
        assertEquals(stored to false, ledger.adjust(request, emptyList(), 99))
        for (other in listOf(adjustment(10, 13), adjustment(10, 12, "Corte"), request.copy(partId = UUID(9, 9)))) {
            conflict("Chave reutilizada com dados diferentes") { ledger.adjust(other, listOf("Corte"), 10) }
        }
        val loss = stored.copy(kind = PartMoveKind.LOSS)
        conflict("Chave reutilizada com dados diferentes") { parts(loss).adjust(request, emptyList(), 10) }
    }

    @Test fun aPartAdjustmentIsUndoneByAnotherAdjustment() {
        val stored = parts().adjust(adjustment(10, 12), emptyList(), 10).first
        val undo = PartMove(UUID(4, 4), part, PartMoveKind.REVERSAL, 2, "Engano", stored.id)
        conflict("O ajuste do estoque se corrige com outro ajuste") { parts(stored).move(undo, PartBalance(12)) }
        assertFalse(PartMoveKind.ADJUST.manual || PartMoveKind.ADJUST.counting)
    }

    /** O físico negativo e o de seis casas voltam como a tela os mostrou; outro texto é recusado. */
    @Test fun theShownBalanceKeepsItsSignAndItsPlaces() {
        assertEquals(listOf(q("-12"), q("0.333333")), listOf(shownBalance("-12"), shownBalance("0.333333")))
        for (text in listOf("", "1,5", "1.", "1.1234567", "--1", "1e3", "1234567890123")) {
            val refusal = assertThrows<DomainError.Invalid>(text) { shownBalance(text) }
            assertEquals("Informe o estoque atual como a tela o mostra", refusal.message)
        }
    }

    @Test fun thePartAdjustmentNamesThePartAndTheStage() {
        assertEquals("Lateral · Pronta: de 40 para 25 peças", adjustment(40, 25).detail("Lateral"))
        assertEquals("Lateral · Corte: de -2 para 1 peça", adjustment(-2, 1, "Corte").detail("Lateral"))
    }

    @Test fun aProductAdjustmentRepeatsOnlyWithTheSameData() {
        val adjustment = FinishedAdjustment(UUID(5, 1), UUID(5, 2), StockTarget(10, 1))
        assertFalse(adjustment.repeats(null))
        assertTrue(adjustment.repeats(adjustment.copy()))
        for (stored in listOf(adjustment.copy(to = StockTarget(10, 2)), adjustment.copy(productId = UUID(9, 9)))) {
            conflict("Chave reutilizada com dados diferentes") { adjustment.repeats(stored) }
        }
        assertEquals("Kit Festa: de 10 para 1 unidade", adjustment.detail("Kit Festa"))
        assertEquals("Kit Festa: de 1 para 0 unidades", adjustment.copy(to = StockTarget(1, 0)).detail("Kit Festa"))
    }

    /** O ajuste soma no físico; só ele deixa o disponível negativo, e a recontagem pendente sozinha para em zero. */
    @Test fun theProductBalanceCountsTheAdjustmentAndMayGoBelowZero() {
        val balance = KitBalance(opening = 10, produced = 0, sold = 3, reserved = 4, adjusted = 5)
        assertEquals(listOf(12L, 8L, 8L), listOf(balance.physical, balance.unreserved, balance.available))
        val short = balance.copy(adjusted = -5)
        assertEquals(listOf(2L, -2L, -2L), listOf(short.physical, short.unreserved, short.available))
        assertEquals(0L, KitBalance(opening = 5, produced = 0, sold = 0, reserved = 3, disputed = 4).available)
        assertEquals(1L, KitBalance(opening = 5, produced = 0, sold = 0, reserved = 3, disputed = 1).available)
        assertEquals(-2L, short.copy(disputed = 4).available)
    }
}
