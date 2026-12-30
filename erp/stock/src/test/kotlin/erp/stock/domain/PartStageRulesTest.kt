package erp.stock.domain

import erp.engineering.api.CatalogEntry
import erp.engineering.api.ProductionSheet
import erp.engineering.api.PublishedPiece
import erp.engineering.api.PublishedProduct
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.UnitCost
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.adapters.web.StockJson
import erp.stock.api.planning.PartBalance
import erp.stock.api.production.StageTarget
import erp.stock.api.production.StockNeed
import erp.stock.api.production.StockedParts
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
import java.util.UUID

/** O livro de quem só tem estes movimentos: as somas e o médio que o banco devolveria saem de cada lançamento. */
internal fun ledgerOf(events: List<PartEvent>) = events.fold(PartLedger(emptyList(), emptyList(), emptyMap()), PartLedger::plus)

/** Saldo de peças por etapa e custo médio, sem banco. */
@Tag("unit")
class PartStageRulesTest {
    private val part = UUID.randomUUID()
    private val order = UUID.randomUUID()

    private fun cost(value: String) = UnitCost.of(BigDecimal(value))

    private fun conflict(message: String, block: () -> Unit) = assertEquals(message, assertThrows<DomainError.Conflict>(block).message)

    private fun move(
        kind: PartMoveKind,
        quantity: Int,
        stage: String? = null,
        unitCost: UnitCost? = null,
        origin: UUID? = null,
        orderId: UUID? = null,
    ) = PartMove(UUID.randomUUID(), part, kind, quantity, "Inventário", origin, stage, unitCost, orderId)

    /** Grava o movimento sobre os eventos anteriores, como o serviço faria. */
    private fun record(events: List<PartEvent>, move: PartMove, current: PartBalance) = events + ledgerOf(events).move(move, current).first

    private fun effect(event: PartEvent) = event.physical to event.reserved

    @Test fun openingIsOncePerPartAndStage() {
        val cut = record(emptyList(), move(PartMoveKind.OPENING, 5, "Corte"), PartBalance())
        val both = record(cut, move(PartMoveKind.OPENING, 4), PartBalance())
        assertEquals(listOf("Corte", null), both.map { it.stage })
        conflict("O inventário inicial desta peça já foi registrado") {
            ledgerOf(both).move(move(PartMoveKind.OPENING, 1, "Corte"), PartBalance(5))
        }
        val gained = record(both, move(PartMoveKind.GAIN, 2, "Dobra"), PartBalance())
        assertEquals(3 to 0, effect(ledgerOf(gained).move(move(PartMoveKind.OPENING, 3, "Dobra"), PartBalance(2)).first))
    }

    @Test fun stagesOtherThanReadyRefuseAssemblyMoves() {
        val ledger = ledgerOf(emptyList())
        val assembly = listOf(PartMoveKind.RESERVE, PartMoveKind.RELEASE, PartMoveKind.ASSEMBLY, PartMoveKind.ASSEMBLE_RESERVED)
        for (kind in assembly) {
            conflict("Esta operação vale só para peças prontas") { ledger.move(move(kind, 1, "Corte"), PartBalance(10)) }
        }
        assertEquals(assembly, PartMoveKind.entries.filterNot { it.anyStage })
        assertEquals(1 to 0, effect(ledger.move(move(PartMoveKind.GAIN, 1, "Corte"), PartBalance()).first))
    }

    @Test fun freeIsCheckedPerStage() {
        val ready = record(emptyList(), move(PartMoveKind.OPENING, 10), PartBalance())
        val events = record(ready, move(PartMoveKind.OPENING, 2, "Corte"), PartBalance())
        conflict("Saldo livre insuficiente: 2 livres, 3 pedidas") {
            ledgerOf(events).move(move(PartMoveKind.LOSS, 3, "Corte"), PartBalance(2))
        }
        assertEquals(-2 to 0, effect(ledgerOf(events).move(move(PartMoveKind.LOSS, 2, "Corte"), PartBalance(2)).first))
        val reserved = record(events, move(PartMoveKind.RESERVE, 4), PartBalance(10))
        conflict("Reserva manual insuficiente: 0 reservadas, 1 pedida") {
            ledgerOf(events).move(move(PartMoveKind.RELEASE, 1), PartBalance(10, 4))
        }
        assertEquals(0 to -4, effect(ledgerOf(reserved).move(move(PartMoveKind.RELEASE, 4), PartBalance(10, 4)).first))
    }

    @Test fun theOpeningAndTheGainCountTheStock() {
        assertEquals(listOf(PartMoveKind.OPENING, PartMoveKind.GAIN), PartMoveKind.entries.filter { it.counting })
    }

    @Test fun systemMovesAreNotManual() {
        val system = listOf(PartMoveKind.ADJUST, PartMoveKind.EXCESS, PartMoveKind.ALLOCATE, PartMoveKind.GIVE_BACK, PartMoveKind.LEFTOVER)
        assertEquals(system, PartMoveKind.entries.filterNot { it.manual })
        assertEquals(PartMoveKind.LOSS, PartMoveKind.parse("loss"))
        // O ajuste para mais só existe nas linhas antigas: quem ajusta lança o ajuste do estoque (ADR 0055).
        for (key in listOf("gain", "adjust", "excess", "allocate", "giveBack", "leftover", "partner")) {
            assertEquals("Tipo de movimento inválido", assertThrows<DomainError.Invalid> { PartMoveKind.parse(key) }.message)
        }
        val excess = move(PartMoveKind.EXCESS, 5, "Corte", cost("4"), orderId = order)
        val events = record(emptyList(), excess, PartBalance())
        conflict("Este movimento se desfaz pela OS") {
            ledgerOf(events).move(move(PartMoveKind.REVERSAL, 5, "Corte", origin = excess.id), PartBalance(5))
        }
        val undone = ledgerOf(events).move(move(PartMoveKind.REVERSAL, 5, "Corte", origin = excess.id, orderId = order), PartBalance(5))
        assertEquals(-5 to 0, effect(undone.first))
        assertEquals(order, undone.first.orderId)
        conflict("Este movimento se desfaz pela OS") {
            val other = UUID.randomUUID()
            ledgerOf(events).move(move(PartMoveKind.REVERSAL, 5, "Corte", origin = excess.id, orderId = other), PartBalance(5))
        }
        val gained = record(events, move(PartMoveKind.GAIN, 2, "Corte"), PartBalance(5))
        val lost = record(gained, move(PartMoveKind.LOSS, 1, "Corte"), PartBalance(7))
        val loss = move(PartMoveKind.REVERSAL, 1, "Corte", origin = lost.last().id)
        val withLoss = ledgerOf(record(lost, loss, PartBalance(6)))
        val reversal = move(PartMoveKind.REVERSAL, 5, "Corte", origin = excess.id, orderId = order)
        assertEquals(-5, withLoss.move(reversal, PartBalance(7)).first.physical)
        assertNull(undone.first.average)
        conflict("Confira o saldo, a origem e os dados do movimento") {
            ledgerOf(events).move(move(PartMoveKind.REVERSAL, 5, origin = excess.id, orderId = order), PartBalance(5))
        }
    }

    @Test fun movingAverage() {
        val first = PartCost.after(0, null, 10, cost("2"), null)
        assertEquals(cost("2"), first)
        val second = PartEvent(UUID.randomUUID(), part, PartMoveKind.EXCESS, 10, 10, 0, "OS", null, "Corte", cost("4"), order, cost("3"))
        assertEquals(cost("3"), PartCost.after(10, first, 10, cost("4"), null))
        assertEquals(cost("3"), PartCost.after(20, cost("3"), -5, null, null))
        assertEquals(cost("3"), PartCost.after(20, cost("3"), -5, cost("9"), null))
        assertEquals(cost("1"), PartCost.after(15, cost("3"), -10, null, second))
        assertNull(PartCost.after(10, cost("3"), -10, null, second))
        assertEquals(cost("0"), PartCost.after(12, cost("3"), -10, null, second))

        val events = record(emptyList(), move(PartMoveKind.OPENING, 10, "Corte", cost("2")), PartBalance())
        val valued = record(events, move(PartMoveKind.EXCESS, 10, "Corte", cost("4"), orderId = order), PartBalance(10))
        assertEquals(listOf(cost("2"), cost("3")), valued.map { it.average })
        assertEquals(cost("3"), ledgerOf(valued).move(move(PartMoveKind.LOSS, 5, "Corte"), PartBalance(20)).first.average)
    }

    /** Na pronta, perdas e montagens podem levar peças do lote (fora dos movimentos): o peso do médio nunca fica negativo. */
    @Test fun readyAverageIgnoresLotPiecesTakenOut() {
        val opening = record(emptyList(), move(PartMoveKind.OPENING, 10, unitCost = cost("3")), PartBalance())
        val lost = record(opening, move(PartMoveKind.LOSS, 15), PartBalance(20))
        assertEquals(-5L, lost.sumOf { it.physical.toLong() })
        val back = ledgerOf(lost).move(move(PartMoveKind.GIVE_BACK, 10, unitCost = cost("4"), orderId = order), PartBalance(5)).first
        assertEquals(cost("4"), back.average)
        val few = ledgerOf(lost).move(move(PartMoveKind.GIVE_BACK, 3, unitCost = cost("4"), orderId = order), PartBalance(5)).first
        assertEquals(cost("4"), few.average)
    }

    @Test fun gainEntersAtTheCurrentAverage() {
        assertEquals(cost("2.5"), PartCost.after(4, cost("2.5"), 6, null, null))
        val events = record(emptyList(), move(PartMoveKind.OPENING, 4, "Corte", cost("2.5")), PartBalance())
        val gain = ledgerOf(events).move(move(PartMoveKind.GAIN, 6, "Corte"), PartBalance(4)).first
        assertEquals(cost("2.5"), gain.average)
        assertNull(gain.unitCost)
    }

    @Test fun unvaluedOpeningKeepsTheAverageNull() {
        assertNull(PartCost.after(0, null, 10, null, null))
        val opening = ledgerOf(emptyList()).move(move(PartMoveKind.OPENING, 10, "Corte"), PartBalance()).first
        assertNull(opening.average)
        assertEquals(cost("5"), PartCost.after(10, null, 10, cost("5"), null))
        assertNull(PartCost.after(10, null, -4, null, opening.copy(unitCost = cost("5"))))
        assertNull(PartCost.after(10, null, 0, null, opening.copy(unitCost = cost("5"))))
    }

    @Test fun readyOffersOnlyMovedStock() {
        assertEquals(5, PartStages.offerable(null, free = 30, moved = 5))
        assertEquals(4, PartStages.offerable(null, free = 4, moved = 5))
        assertEquals(7, PartStages.offerable("Corte", 7, 7))
        assertEquals(7, PartStages.offerable("Corte", 7, 2))
        val stages = mapOf(PartStage(part, null) to 5L, PartStage(part, "Corte") to 7L)
        assertEquals(listOf(null, "Corte"), stages.keys.map { it.stage })
        assertEquals(7L, stages[PartStage(part, "Corte")])
    }

    @Test fun readyAllocationKeepsThePhysical() {
        val events = record(emptyList(), move(PartMoveKind.OPENING, 10), PartBalance())
        val ready = ledgerOf(events).move(move(PartMoveKind.ALLOCATE, 3, orderId = order), PartBalance(10)).first
        assertEquals(Triple(3, 0, 0), Triple(ready.quantity, ready.physical, ready.reserved))
        val moved = events.sumOf { it.physical.toLong() } - ready.quantity
        assertEquals(7, PartStages.offerable(null, free = 10, moved = moved))
        val cut = record(emptyList(), move(PartMoveKind.OPENING, 10, "Corte"), PartBalance())
        assertEquals(-3, ledgerOf(cut).move(move(PartMoveKind.ALLOCATE, 3, "Corte", orderId = order), PartBalance(10)).first.physical)
        conflict("Saldo livre insuficiente: 2 livres, 3 pedidas") {
            ledgerOf(cut).move(move(PartMoveKind.ALLOCATE, 3, "Corte", orderId = order), PartBalance(2))
        }
    }

    @Test fun replayComparesStageAndCost() {
        val opening = move(PartMoveKind.OPENING, 10, "Corte", cost("2"))
        val events = record(emptyList(), opening, PartBalance())
        val (same, created) = ledgerOf(events).move(opening, PartBalance(10))
        assertFalse(created)
        assertEquals(opening.id, same.id)
        assertTrue(ledgerOf(emptyList()).move(opening, PartBalance()).second)
        for (other in listOf(opening.copy(stage = "Dobra"), opening.copy(unitCost = cost("3")), opening.copy(orderId = order))) {
            conflict("Confira o saldo, a origem e os dados do movimento") { ledgerOf(events).move(other, PartBalance(10)) }
        }
    }

    /** O livro confere o que o banco somou, sem a história: o inventário inicial, o médio e a reserva já dada vêm prontos. */
    @Test fun theLedgerTrustsTheStoredTotals() {
        val totals = listOf(PartStageTotal(part, "Corte", 4, 0, 0, opened = true), PartStageTotal(part, null, 5, 0, 5))
        val ledger = PartLedger(emptyList(), totals, mapOf(PartStage(part, "Corte") to cost("2")))
        conflict("O inventário inicial desta peça já foi registrado") {
            ledger.move(move(PartMoveKind.OPENING, 1, "Corte"), PartBalance(4))
        }
        assertEquals(cost("2"), ledger.average(part, "Corte"))
        assertNull(ledger.average(part, null))
        assertEquals(cost("3"), ledger.move(move(PartMoveKind.GIVE_BACK, 4, "Corte", cost("4")), PartBalance(4)).first.average)
        val source = move(PartMoveKind.GAIN, 5)
        val gain = ledgerOf(emptyList()).move(source, PartBalance()).first
        conflict("As peças deste lançamento já foram reservadas para uma OS") {
            PartLedger(listOf(gain), totals, emptyMap()).move(move(PartMoveKind.REVERSAL, 5, origin = gain.id), PartBalance(9))
        }
    }

    /** Cada lançamento da mesma transação confere as somas com os anteriores dela; a etapa que zera fica sem médio. */
    @Test fun theLedgerFollowsWhatTheTransactionRecords() {
        val opening = ledgerOf(emptyList()).move(move(PartMoveKind.OPENING, 5, unitCost = cost("2")), PartBalance()).first
        val opened = ledgerOf(emptyList()) + opening
        val given = opened + opened.move(move(PartMoveKind.ALLOCATE, 3, orderId = order), PartBalance(5)).first
        assertEquals(listOf(PartStageTotal(part, null, 5, 0, 3, opened = true)), given.totals)
        val reserved = given + given.move(move(PartMoveKind.RESERVE, 1), PartBalance(5)).first
        assertEquals(listOf(PartStageTotal(part, null, 5, 1, 3, opened = true)), reserved.totals)
        assertEquals(cost("2"), opened.average(part, null))
        assertNull((opened + opened.move(move(PartMoveKind.LOSS, 5), PartBalance(5)).first).average(part, null))
    }

    /** A etapa pode sair do roteiro depois do lançamento: a repetição dele não a confere de novo, e o lançamento novo confere. */
    @Test fun aRepeatedMoveKeepsAStageThatLeftTheRoute() {
        val opening = move(PartMoveKind.OPENING, 5, "Pintura")
        val ledger = ledgerOf(record(emptyList(), opening, PartBalance()))
        ledger.requireStage(opening, listOf("Corte"))
        conflict("Etapa ausente no roteiro da peça") { ledger.requireStage(move(PartMoveKind.GAIN, 1, "Pintura"), listOf("Corte")) }
    }

    @Test fun historyShowsStageCostAndOrderOnlyWhenPresent() {
        val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
            .addModule(StockJson().partEntries()).keyedEnums().build()
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val ready = PartEntry(key, key, PartMoveKind.GAIN, 1, 1, 0, "Achei", null, false)
        val cut = ready.copy(kind = PartMoveKind.EXCESS, stage = "Corte", unitCost = Money.of(BigDecimal("2.5")), orderId = key)
        assertEquals(
            """[{"id":"$key","partId":"$key","kind":"gain","quantity":1,"physical":1,"reserved":0,"reason":"Achei","origin":null,""" +
                """"reversed":false,"reversible":false},{"id":"$key","partId":"$key","kind":"excess","quantity":1,"physical":1,""" +
                """"reserved":0,"reason":"Achei","origin":null,"reversed":false,"stage":"Corte","unitCost":"2.50","orderId":"$key",""" +
                """"reversible":false}]""",
            json.writeValueAsString(listOf(ready, cut)),
        )
    }

    /** A rota aceita custo só no inventário inicial, só de quem vê custos e com duas casas (ADR 0016). */
    @Test fun typedCostIsOnlyForTheOpeningOfWhoSeesCosts() {
        assertNull(PartCost.typed(PartMoveKind.LOSS, null, false))
        assertEquals(cost("2.5"), PartCost.typed(PartMoveKind.OPENING, "2.50", true))
        val invalid = { text: String -> assertThrows<DomainError.Invalid> { PartCost.typed(PartMoveKind.OPENING, text, true) }.message }
        assertEquals(PartCost.INVALID_COST, invalid("2.555"))
        assertEquals(PartCost.INVALID_COST, invalid("-1"))
        val elsewhere = assertThrows<DomainError.Invalid> { PartCost.typed(PartMoveKind.GAIN, "1", true) }
        assertEquals("Informe o custo somente no inventário inicial", elsewhere.message)
        assertThrows<DomainError.Forbidden> { PartCost.typed(PartMoveKind.OPENING, "1", false) }
    }

    @Test fun stageMustBeInTheRoutesExceptToReverse() {
        val names = listOf("Corte", "Dobra")
        PartStages.requireStage(move(PartMoveKind.OPENING, 1), emptyList())
        PartStages.requireStage(move(PartMoveKind.OPENING, 1, "Dobra"), names)
        PartStages.requireStage(move(PartMoveKind.REVERSAL, 1, "Pintura", origin = UUID.randomUUID()), names)
        conflict("Etapa ausente no roteiro da peça") { PartStages.requireStage(move(PartMoveKind.OPENING, 1, "Pintura"), names) }
    }

    @Test fun theLedgerChecksTheBalanceOfItsStage() {
        val other = UUID.randomUUID()
        val totals =
            listOf(PartStageTotal(other, "Corte", 2, 0, 0), PartStageTotal(part, null, 9, 1, 0), PartStageTotal(part, "Corte", 7, 2, 0))
        assertEquals(PartBalance(30, 4), PartStages.current(part, null, PartBalance(30, 4), totals))
        assertEquals(PartBalance(), PartStages.current(part, null, null, totals))
        assertEquals(PartBalance(7, 2), PartStages.current(part, "Corte", PartBalance(30, 4), totals))
        assertEquals(PartBalance(2, 0), PartStages.current(other, "Corte", null, totals))
        assertEquals(PartBalance(), PartStages.current(part, "Dobra", PartBalance(30, 4), totals))
    }

    /**
     * Revisão final C1: a reserva automática da pronta não tira o físico, então o livre pronto ainda conta as peças dadas à OS. O
     * estorno de um lançamento da pronta (inventário, ajuste ou o excedente pronto) só leva o que a reserva automática não deu.
     */
    @Test fun aReadyReversalLeavesWhatTheAutomaticReservationGave() {
        val opening = move(PartMoveKind.OPENING, 5)
        val opened = record(emptyList(), opening, PartBalance())
        val given = record(opened, move(PartMoveKind.ALLOCATE, 3, orderId = order), PartBalance(5))
        val reversal = move(PartMoveKind.REVERSAL, 5, origin = opening.id)
        conflict("As peças deste lançamento já foram reservadas para uma OS") { record(given, reversal, PartBalance(5)) }
        assertEquals(-5, ledgerOf(opened).move(reversal, PartBalance(5)).first.physical)
        // O ajuste de 4 depois da reserva de 3: sobram 6 que a reserva não deu, e o ajuste se estorna.
        val gain = move(PartMoveKind.GAIN, 4)
        val more = record(given, gain, PartBalance(5))
        assertEquals(-4, ledgerOf(more).move(move(PartMoveKind.REVERSAL, 4, origin = gain.id), PartBalance(9)).first.physical)
        val excess = PartMove(UUID.randomUUID(), part, PartMoveKind.EXCESS, 5, "Excedente", null, orderId = order)
        val stocked = record(emptyList(), excess, PartBalance())
        val taken = record(stocked, move(PartMoveKind.ALLOCATE, 5, orderId = UUID.randomUUID()), PartBalance(5))
        val undo = PartMove(UUID.randomUUID(), part, PartMoveKind.REVERSAL, 5, "Estorno", excess.id, orderId = order)
        conflict("As peças deste lançamento já foram reservadas para uma OS") { record(taken, undo, PartBalance(5)) }
        val cut = record(emptyList(), move(PartMoveKind.OPENING, 5, "Corte"), PartBalance())
        val cutGiven = record(cut, move(PartMoveKind.ALLOCATE, 3, "Corte", orderId = order), PartBalance(5))
        conflict("Saldo livre insuficiente: 2 livres, 5 pedidas") {
            record(cutGiven, move(PartMoveKind.REVERSAL, 5, "Corte", origin = cut.first().id), PartBalance(2))
        }
    }

    /**
     * A2-26 (2), decisão de 11/12: a "Sobra da OS" encerrada não mexe no físico (as concluídas do lote e as prontas que a OS
     * guardava já estão na pronta) e devolve ao oferecível o que ela soma; com ela, o inventário dado à OS volta a se estornar.
     */
    @Test fun aClosedOrdersLeftoverIsOfferedWithoutTouchingThePhysical() {
        val opening = move(PartMoveKind.OPENING, 5)
        val given = record(record(emptyList(), opening, PartBalance()), move(PartMoveKind.ALLOCATE, 3, orderId = order), PartBalance(5))
        val left = ledgerOf(given).move(move(PartMoveKind.LEFTOVER, 4, orderId = order), PartBalance()).first
        assertEquals(Triple(4, 0, 0), Triple(left.quantity, left.physical, left.reserved))
        val events = given + left
        val moved = events.sumOf { it.physical.toLong() - it.kind.given(it.quantity) }
        assertEquals(6L, PartStages.offerable(null, free = 9, moved = moved))
        assertEquals(-5, ledgerOf(events).move(move(PartMoveKind.REVERSAL, 5, origin = opening.id), PartBalance(9)).first.physical)
    }

    /**
     * Revalidação R3C: o histórico diz se o lançamento ainda se estorna, pela mesma regra do [PartLedger]: o manual não estornado,
     * que não é estorno e, na pronta, não leva peças que a reserva automática já deu a uma OS ([ready]).
     */
    @Test fun theHistoryTellsWhetherAnEntryCanStillBeReversed() {
        fun entry(kind: PartMoveKind, physical: Int, stage: String? = null, reversed: Boolean = false) =
            PartEntry(UUID.randomUUID(), part, kind, physical, physical, 0, "Contagem", null, reversed, stage)
        val opening = entry(PartMoveKind.OPENING, 5)
        assertTrue(opening.reversibleWith(PartStageTotal(part, null, 5, 0, 0)))
        assertTrue(opening.reversibleWith(null))
        assertFalse(opening.reversibleWith(PartStageTotal(part, null, 5, 0, 3)))
        // O ajuste de 4 depois da reserva de 3: sobram 6 que a reserva não deu, e o ajuste se estorna.
        assertTrue(entry(PartMoveKind.GAIN, 4).reversibleWith(PartStageTotal(part, null, 9, 0, 3)))
        assertTrue(entry(PartMoveKind.OPENING, 5, "Corte").reversibleWith(PartStageTotal(part, null, 0, 0, 3)))
        assertFalse(entry(PartMoveKind.OPENING, 5, reversed = true).reversibleWith(null))
        assertFalse(entry(PartMoveKind.REVERSAL, -5).reversibleWith(null))
        assertFalse(entry(PartMoveKind.EXCESS, 5).reversibleWith(null))
    }

    /**
     * Re-revisão I-R1: sem reserva automática, a pronta segue só o livre. Com 100 concluídas, o inventário de 5 e a montagem de
     * 50 deixam a soma dos movimentos em −45, mas o livre de 55 cobre o estorno do inventário.
     */
    @Test fun aReadyReversalWithoutAutomaticReservationFollowsTheFree() {
        val opening = move(PartMoveKind.OPENING, 5)
        val assembled = record(record(emptyList(), opening, PartBalance(100)), move(PartMoveKind.ASSEMBLY, 50), PartBalance(105))
        val reversal = ledgerOf(assembled).move(move(PartMoveKind.REVERSAL, 5, origin = opening.id), PartBalance(55)).first
        assertEquals(-5, reversal.physical)
    }

    /** As sub-linhas saem fora da pronta, pelo alfabeto; o custo médio só para quem vê custos. */
    @Test fun stageRowsShowTheAverageOnlyWithCosts() {
        val other = UUID.randomUUID()
        val totals = listOf(
            PartStageTotal(part, null, 4, 0, 0),
            PartStageTotal(part, "Dobra", 3, 1, 0),
            PartStageTotal(part, "Corte", 10, 0, 0),
            PartStageTotal(other, "Corte", 1, 0, 0),
        )
        val averages = mapOf(PartStage(part, "Corte") to cost("2.505"), PartStage(part, null) to cost("1"))
        val shown = StagedStock(totals, averages, costs = true)
        assertEquals(
            listOf(PartStageRow("Corte", 10, 0, 10, Money.of(BigDecimal("2.51"))), PartStageRow("Dobra", 3, 1, 2, null)),
            shown.rows(part),
        )
        assertEquals(Money.of(BigDecimal.ONE), shown.average(part, null))
        assertEquals(setOf(part, other), shown.parts)
        val hidden = StagedStock(totals, averages, costs = false)
        assertEquals(listOf(null, null), hidden.rows(part).map { it.averageCost })
        assertNull(hidden.average(part, null))
    }

    /** As etapas da peça saem dos roteiros vigentes, sem repetir e sem a última de cada roteiro, que é a pronta. */
    @Test fun stageNamesLeaveOutTheLastStepOfEachRoute() {
        val (a, b) = UUID.randomUUID() to UUID.randomUUID()
        fun sheet(product: UUID, vararg route: String) = ProductionSheet(
            PublishedProduct(product, "P", "Produto", 1, null),
            listOf(PublishedPiece("Peça", 1, route.map { RouteStep(it) }, part)),
            emptyList(),
            emptyMap<String, Quantity>(),
        )
        val sheets = listOf(sheet(a, "Corte", "Dobra", "Montagem"), sheet(b, "Corte", "Pintura"))
        val read = partSheets(sheets.map { it.product }, setOf(a, b)) { sheets }
        assertEquals(listOf("Corte", "Dobra"), read.stages[part])
    }

    @Test fun historyHidesTheCostFromWhoDoesNotSeeCosts() {
        val key = UUID.randomUUID()
        val entry = PartEntry(key, part, PartMoveKind.OPENING, 1, 1, 0, "Inventário", null, false, "Corte", Money.of(BigDecimal.ONE))
        val history = Page(listOf(entry), null)
        val sheets = PartSheets(emptyMap(), emptyMap())
        val catalog = CatalogEntry(part, "A", "Peça A")
        fun detail(costs: Boolean) =
            PartDetail.of(catalog, null, emptyList(), null, sheets, StagedStock(emptyList(), emptyMap(), costs), history)
        assertEquals(Money.of(BigDecimal.ONE), detail(true).history.items.single().unitCost)
        assertNull(detail(false).history.items.single().unitCost)
        assertEquals(listOf(true, false), listOf(detail(true).showsCosts, detail(false).showsCosts))
    }

    /** Economia: o estorno que tira peças das concluídas só passa se o livre de cada uma cobrir o que sai (antes no Planejamento). */
    @Test fun aReversalTakesOnlyFreeCompletedParts() {
        val (wheel, roof) = UUID.randomUUID() to UUID.randomUUID()
        val balances = mapOf(wheel to PartBalance(10, 6), roof to PartBalance(3))
        PartStages.requireReversible(mapOf(wheel to 4L, roof to 3L), null, balances, emptyList())
        for (refused in listOf(mapOf(wheel to 5L), mapOf(roof to 4L), mapOf(UUID.randomUUID() to 1L))) {
            conflict("As peças deste apontamento já seguiram no roteiro") {
                PartStages.requireReversible(refused, null, balances, emptyList())
            }
        }
        // As que a OS do apontamento guarda são dela: o estorno as tira, menos as que já saíram do estoque.
        val cut = mapOf(wheel to 8L)
        PartStages.requireReversible(cut, null, mapOf(wheel to PartBalance(8, 8)), emptyList(), held = cut)
        conflict("As peças deste apontamento já seguiram no roteiro") {
            PartStages.requireReversible(cut, null, mapOf(wheel to PartBalance(8, 8, unbacked = 6)), emptyList(), held = cut)
        }
    }

    /**
     * O estorno do apontamento com excedente no estoque: o pronto conta com as concluídas, uma vez (100 + 5 pedem 105 livres);
     * o de uma etapa pede o livre da peça·etapa.
     */
    @Test fun aReversalTakesTheStockedExcessOnlyWhileItIsFree() {
        fun excess(stage: String?) = StockedParts(UUID.randomUUID(), order, part, stage, 5, null)
        assertEquals(setOf(part), PartStages.reversed(emptyMap(), excess("Corte")))
        assertEquals(setOf(order, part), PartStages.reversed(mapOf(order to 1L), excess(null)))
        assertEquals(emptySet<UUID>(), PartStages.reversed(emptyMap(), null))
        val ready = mapOf(part to PartBalance(105, 1))
        conflict("As peças deste apontamento já seguiram no roteiro") {
            PartStages.requireReversible(mapOf(part to 100L), excess(null), ready, emptyList())
        }
        PartStages.requireReversible(mapOf(part to 100L), excess(null), mapOf(part to PartBalance(105)), emptyList())
        PartStages.requireReversible(emptyMap(), excess(null), mapOf(part to PartBalance(5)), emptyList())
        val cut = listOf(PartStageTotal(part, "Corte", 5, 1, 0), PartStageTotal(part, "Dobra", 5, 0, 0))
        conflict("O excedente deste apontamento já saiu do estoque") {
            PartStages.requireReversible(emptyMap(), excess("Corte"), emptyMap(), cut)
        }
        PartStages.requireReversible(emptyMap(), excess("Dobra"), emptyMap(), cut)
        conflict("O excedente deste apontamento já saiu do estoque") {
            PartStages.requireReversible(emptyMap(), excess("Lixa"), mapOf(part to PartBalance(50)), cut)
        }
        // A2-26: o excedente pronto dado a uma OS aberta já saiu do livre; a recusa diz que ele foi reservado, não que seguiu.
        val given = listOf(PartStageTotal(part, null, 5, 0, 5))
        conflict("As peças deste lançamento já foram reservadas para uma OS") {
            PartStages.requireReversible(mapOf(part to 100L), excess(null), mapOf(part to PartBalance(105, 5)), given)
        }
        PartStages.requireReversible(emptyMap(), excess("Dobra"), emptyMap(), cut + given)
    }
    private fun need(quantity: Int, vararg targets: StageTarget) = StockNeed(UUID.randomUUID(), 0, part, quantity, targets.toList())

    private val cutTarget = StageTarget("Corte", 1)

    /** A reserva automática vai à OS mais antiga até a necessidade dela; a sobra vai à seguinte, e nada sem oferecível. */
    @Test fun allocationGoesToTheOldestUpToItsNeed() {
        val oldest = need(5, cutTarget)
        val next = need(6, cutTarget)
        val allocations = PartStages.allocate(mapOf("Corte" to 8L), listOf(oldest, next))
        assertEquals(listOf(oldest to 5, next to 3), allocations.map { it.need to it.quantity })
        assertEquals(emptyList<Allocation>(), PartStages.allocate(mapOf("Corte" to 0L), listOf(oldest, next)))
        assertEquals(emptyList<Allocation>(), PartStages.allocate(emptyMap(), listOf(oldest)))
    }

    /** Pronta 3 e Corte 4 para uma necessidade de 10, pronta primeiro: 3 prontas e 4 de Corte, cada oferecível uma vez. */
    @Test fun allocationTakesTheMostAdvancedTargetFirst() {
        val ready = StageTarget(null, 2)
        val first = need(10, ready, cutTarget)
        val allocations = PartStages.allocate(mapOf(null to 3L, "Corte" to 4L), listOf(first, need(1, ready, cutTarget)))
        assertEquals(listOf(ready to 3, cutTarget to 4), allocations.map { it.target to it.quantity })
        val partial = PartStages.allocate(mapOf(null to 3L, "Corte" to 4L), listOf(need(5, ready, cutTarget)))
        assertEquals(listOf(3, 2), partial.map { it.quantity })
    }

    /** A pronta oferece só o que os movimentos trouxeram e não foi reservado; a etapa, o livre dela; outra peça não conta. */
    @Test fun offerablesReadReadyOnlyFromMovements() {
        val other = PartStageTotal(UUID.randomUUID(), "Corte", 9, 0, 0)
        val totals = listOf(PartStageTotal(part, null, 10, 0, 3), PartStageTotal(part, "Corte", 6, 1, 2), other)
        assertEquals(mapOf(null to 7L, "Corte" to 5L), PartStages.offerables(part, PartBalance(30), totals))
        assertEquals(mapOf(null to 0L, "Corte" to 5L), PartStages.offerables(part, null, totals))
    }

    /** Achado 14 do manual: as presas na reserva manual não vão para outra OS, mesmo com o livre das que uma OS concluiu. */
    @Test fun offerablesLeaveTheManuallyReservedReadyOnes() {
        val totals = listOf(PartStageTotal(part, null, 10, 4, 3))
        assertEquals(mapOf<String?, Long>(null to 3L), PartStages.offerables(part, PartBalance(30, 7), totals))
    }
}
