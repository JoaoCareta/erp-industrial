package erp

import erp.outsourcing.domain.Closure
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.LotState
import erp.outsourcing.domain.PieceService
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.outsourcing.domain.kitsRoom
import erp.outsourcing.domain.lotName
import erp.outsourcing.domain.stepTarget
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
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
import java.util.UUID

/** Envio a terceiros: capacidade da OS e destino das peças devolvidas, sem banco. */
@Tag("unit")
class OutsourcingRulesTest {
    private fun id() = UUID.randomUUID()
    private val lotDay = LocalDate.parse("2026-11-02")
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()

    private fun externalLot(
        quantity: Int,
        completion: Boolean,
        deliveries: List<Delivery> = emptyList(),
        supplements: List<Supplement> = emptyList(),
    ) = ExternalLot(
        id = id(), orderId = id(), pieceIndex = 0, partner = "Pintora", date = lotDay, quantity = quantity,
        unitPrice = Money.of("1.50".toBigDecimal()), unit = ContractUnit.PIECE, releasedOn = null, deliveries = deliveries,
        supplements = supplements, lotNumber = 1, releaseOnCompletion = completion,
    )
    private val day = LocalDate.parse("2026-11-20")
    private val none = PieceService(null, null)
    private val pieces = Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, PieceService(0, 1), "Pintura Silva", day, 5, "1.50")
    private val kits = Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, "Montagem Lima", day, 5, "3")

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    @Test fun lotsTravelWithTheirReturnsSupplementsAndBalances() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val delivery = Delivery(key, LocalDate.parse("2026-11-10"), 6, 1, "Primeira volta", key)
        val supplement = Supplement(key, LocalDate.parse("2026-11-12"), 1, "Reposição")
        val completion = ExternalLot(
            key, key, 1, "Pintora", lotDay, 10, Money.of("1.5".toBigDecimal()), ContractUnit.PIECE, LocalDate.parse("2026-11-20"),
            listOf(delivery), listOf(supplement), 3, true, ReturnTarget(key, key),
        )
        val head = """{"id":"$key","orderId":"$key","pieceIndex":1,"partner":"Pintora","date":"2026-11-02","quantity":10,""" +
            """"unitPrice":"1.50","unit":"piece","""
        val returned = """"deliveries":[{"id":"$key","date":"2026-11-10","returned":6,"lost":1,"note":"Primeira volta",""" +
            """"kitReceiptId":"$key"}],"""
        assertEquals(
            head + """"releasedOn":"2026-11-20",""" + returned +
                """"supplements":[{"id":"$key","date":"2026-11-12","quantity":1,"note":"Reposição"}],"lotNumber":3,""" +
                """"releaseOnCompletion":true,"target":{"material":"$key","unit":"$key"},"stepIndex":null,""" +
                """"releaseEvent":null,"closure":null,""" +
                """"delivered":6,"pending":0,"serviceOnReturned":"9.00","state":"closed","withPartner":4}""",
            json.writeValueAsString(completion),
        )
        val physical = completion.copy(releasedOn = null, supplements = emptyList(), releaseOnCompletion = false, target = null)
        assertEquals(
            head + """"releasedOn":null,""" + returned + """"supplements":[],"lotNumber":3,"releaseOnCompletion":false,"target":null,""" +
                """"stepIndex":1,"releaseEvent":null,"closure":null,"delivered":6,"pending":3,"serviceOnReturned":"9.00",""" +
                """"state":"partial","withPartner":3}""",
            json.writeValueAsString(physical.copy(stepIndex = 1)),
        )
        assertEquals("kit", ContractUnit.KIT.toString())
    }

    @Test fun dispatchFitsTheReleasedOrderCapacity() {
        pieces.requireFits(order()) { 5 }
        kits.requireFits(order()) { 5 }
        // A1-42: cada recusa diz o motivo e o limite; R1-07: por peça, o limite é o que espera na etapa feita pelo terceiro.
        val unread = { error("a capacidade só é lida depois das outras recusas") }
        assertEquals(
            "A OS não está liberada: só OS liberada envia a terceiros",
            conflict { pieces.requireFits(order(OrderStatus.DRAFT), unread) }.message,
        )
        assertEquals(
            "Quantidade acima do que espera na etapa Pintura desta OS: até 4 peças",
            conflict { pieces.requireFits(order()) { 4 } }.message,
        )
        assertEquals(
            "Quantidade acima do que a OS ainda pode mandar a terceiros: até 1 produto",
            conflict { kits.requireFits(order()) { 1 } }.message,
        )
        assertEquals("Esta OS não tem mais produtos para mandar a terceiros", conflict { kits.requireFits(order()) { 0 } }.message)
        assertEquals(
            "A OS de produto intermediário não monta produto: envie as peças dela por peça",
            conflict { kits.requireFits(order(output = OrderOutput(id(), "M1", "Meio", id(), "un")), unread) }.message,
        )
        pieces.requireFits(order(output = OrderOutput(id(), "M1", "Meio", id(), "un"))) { 5 }
        // Terceiro dia, T1-12: sem nenhuma peça esperando na etapa, a recusa diz isso, não "até 0 peças".
        val empty = conflict { pieces.requireFits(order()) { -2 } }
        assertEquals("Nenhuma peça espera na etapa Pintura desta OS", empty.message)
        assertEquals("Nenhuma peça espera na etapa Pintura desta OS", conflict { pieces.requireFits(order()) { 0 } }.message)
        assertEquals(-1, kits.pieceIndex)
        assertNull(kits.stepIndex)
        assertEquals(4L, kitsRoom(9, 5))
        assertEquals(ContractUnit.KIT, ContractUnit.parse("kit"))
        assertEquals("Unidade de contrato inválida", assertThrows<DomainError.Invalid> { ContractUnit.parse("box") }.message)
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, none, "Silva", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, " ", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, "Silva", day, 1, "1.234") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, "Silva", day, 1, "1000000000.01") }
        Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, "Silva", day, 1, "1000000000")
    }

    private fun order(status: OrderStatus = OrderStatus.RELEASED, output: OrderOutput? = null) = OrderView(
        id = pieces.orderId, number = 7, productId = id(), productCode = "K1", productName = "Kit Casinha", version = 1, quantity = 4,
        createdAt = Instant.EPOCH, releasedAt = Instant.EPOCH,
        pieces = listOf(OrderPiece("Roda", 3, listOf(RouteStep("Corte"), RouteStep("Pintura")), id())),
        materials = emptyList(), output = output, status = status,
    )

    @Test fun thePieceOfTheOrderGoesOrTheKitsDo() {
        val order = order()
        assertEquals(order.pieces[0], pieces.piece(order))
        assertEquals("Roda · Pintura", pieces.name(order))
        assertEquals("Pintura", pieces.step(order))
        assertNull(kits.piece(order))
        assertNull(kits.step(order))
        assertEquals("Kit Casinha", kits.name(order))
        val missing = assertThrows<DomainError.Invalid> { pieces.copy(pieceIndex = 1).piece(order) }
        assertEquals("Peça ausente da OS", missing.message)
        // R1-07: a etapa precisa existir no roteiro da peça; o lote antigo, sem etapa, leva só o nome da peça.
        val outside = assertThrows<DomainError.Invalid> { pieces.copy(stepIndex = 2).step(order) }
        assertEquals("Etapa ausente no roteiro da peça", outside.message)
        assertEquals("Roda", lotName(order, ContractUnit.PIECE, 0, null))
        assertEquals("Kit Casinha", lotName(order, ContractUnit.KIT, -1, null))
        // A etapa que o roteiro congelado da OS não tem fica fora do nome.
        assertEquals("Roda", lotName(order, ContractUnit.PIECE, 0, 9))
        assertEquals("Kit Casinha", lotName(order, ContractUnit.KIT, 1, 9))
    }

    @Test fun thePieceDispatchNamesTheStepThePartnerDoes() {
        assertEquals(1, pieces.stepIndex)
        val noStep = assertThrows<DomainError.Invalid> {
            Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, PieceService(0, null), "Silva", day, 1, "1")
        }
        assertEquals("Selecione a etapa feita pelo terceiro", noStep.message)
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, PieceService(0, -1), "Silva", day, 1, "1") }
        assertNull(Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, none, "Silva", day, 1, "1").stepIndex)
    }

    /**
     * Achado 9 do manual (decisão de 22/12/2026): o terceiro faz uma etapa do produto, e a unidade volta à etapa seguinte da
     * fábrica; sem etapa, faz todas, e a unidade volta pronta.
     */
    @Test fun theKitDispatchMayNameOneStepOfTheProduct() {
        val order = order().copy(productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        val assembly = Dispatch.of(order.id, ContractUnit.KIT, PieceService(null, 0), "Silva", day, 5, "1").placed(order)
        assertEquals(listOf(1, 0), listOf(assembly.pieceIndex, assembly.stepIndex))
        assertEquals(listOf("Montagem", "Kit Casinha · Montagem"), listOf(assembly.step(order), assembly.name(order)))
        assertNull(assembly.piece(order))
        assertEquals(kits, kits.placed(order))
        assertEquals(pieces, pieces.placed(order))
        val missing = assertThrows<DomainError.Invalid> { assembly.copy(stepIndex = 2).step(order) }
        assertEquals("Etapa ausente no roteiro do produto", missing.message)
        val over = conflict { assembly.requireFits(order) { 4 } }
        assertEquals("Quantidade acima do que espera na etapa Montagem desta OS: até 4 produtos", over.message)
        assertEquals("Nenhum produto espera na etapa Montagem desta OS", conflict { assembly.requireFits(order) { 0 } }.message)
        // A unidade que volta de uma etapa segue no roteiro: não entra pronta na OS. O complemento sai da fila da etapa.
        val lot = lot(delivery(1, 3, 1)).copy(unit = ContractUnit.KIT, pieceIndex = 1, stepIndex = 0)
        assertNull(lot.kitsIn(delivery(0, 2)))
        val short = conflict { lot.requireAccepts(supplement(2, 1), order) { 0 } }
        assertEquals("Nenhum produto espera na etapa Montagem desta OS", short.message)
    }

    /** As colunas do lote viram o alvo do contrato: a peça, o produto ou o kit inteiro; o lote antigo por peça não tem etapa. */
    @Test fun theColumnsOfTheLotSayWhatThePartnerDoes() {
        assertEquals(StepTarget.Piece(2, 1), stepTarget(ContractUnit.PIECE, 2, 1))
        assertNull(stepTarget(ContractUnit.PIECE, 2, null))
        assertEquals(StepTarget.Product(0), stepTarget(ContractUnit.KIT, 3, 0))
        assertEquals(StepTarget.WholeKit, stepTarget(ContractUnit.KIT, -1, null))
        assertEquals(listOf(StepTarget.Piece(0, 1), StepTarget.WholeKit), listOf(pieces, kits).map { it.target() })
        assertThrows<IllegalStateException> { pieces.copy(stepIndex = null).target() }
        // O complemento pergunta à Produção pela etapa do lote; o kit inteiro não sai de fila nenhuma.
        val asked = mutableListOf<StepTarget>()
        val lost = lot(delivery(1, 3, 1))
        lost.requireAccepts(supplement(2, 1), order()) { target -> 1L.also { asked += target } }
        val kitsLot = lost.copy(unit = ContractUnit.KIT, pieceIndex = -1, stepIndex = null)
        kitsLot.requireAccepts(supplement(2, 1), order()) { error("o kit inteiro não lê fila nenhuma") }
        assertEquals(listOf<StepTarget>(StepTarget.Piece(0, 1)), asked)
    }

    @Test fun theReturnEntersTheMaterialOrTheOrderKits() {
        val target = ReturnTarget(id(), id())
        val piecesLot = lot().copy(target = target)
        assertEquals(target, piecesLot.stocking(delivery(0, 2)))
        assertNull(piecesLot.stocking(delivery(0, 0, 1)))
        assertNull(piecesLot.copy(target = null).stocking(delivery(0, 2)))
        assertNull(piecesLot.kitsIn(delivery(0, 2)))
        val kitsLot = lot().copy(unit = ContractUnit.KIT, pieceIndex = -1, stepIndex = null, target = target)
        assertNull(kitsLot.stocking(delivery(0, 2)))
        assertEquals(2, kitsLot.kitsIn(delivery(0, 2)))
        assertNull(kitsLot.kitsIn(delivery(0, 0, 1)))
        assertEquals(listOf(1, 0), listOf(kitsLot, piecesLot).map { it.kitsLostIn(delivery(0, 0, 1)) })
    }

    private fun lot(vararg deliveries: Delivery, supplements: List<Supplement> = emptyList(), completion: Boolean = true) = ExternalLot(
        UUID.randomUUID(), pieces.orderId, 0, "Pintura Silva", day, 10, Money.of(BigDecimal("1.50")), ContractUnit.PIECE, null,
        deliveries.toList(), supplements, 1, completion, stepIndex = 1,
    )

    /** O complemento do lote por etapa, que só sai da fila da etapa (R1-07); o lote antigo não lê a fila. */
    private fun ExternalLot.accepts(supplement: Supplement, waiting: Long = 99) = requireAccepts(supplement, order()) { waiting }

    private fun delivery(on: Long, returned: Int, lost: Int = 0) = Delivery(UUID.randomUUID(), day.plusDays(on), returned, lost, "ok")

    private fun supplement(on: Long, quantity: Int) = Supplement(UUID.randomUUID(), day.plusDays(on), quantity, "ok")

    @Test fun deliveriesAndSupplementsNeedANoteAndAQuantity() {
        val note = "x".repeat(Limits.NOTE)
        Delivery(UUID.randomUUID(), day, 0, 1, note)
        Delivery(UUID.randomUUID(), day, 1, 0, "x")
        Supplement(UUID.randomUUID(), day, 1, note)
        Supplement(UUID.randomUUID(), day, 1, "x")
        for (wrong in listOf({ delivery(0, 0) }, { delivery(0, -1, 2) }, { delivery(0, 2, -1) })) {
            assertThrows<DomainError.Invalid> { wrong() }
        }
        assertThrows<DomainError.Invalid> { Delivery(UUID.randomUUID(), day, 1, 0, "") }
        assertThrows<DomainError.Invalid> { Delivery(UUID.randomUUID(), day, 1, 0, note + "x") }
        assertThrows<DomainError.Invalid> { supplement(0, 0) }
        assertThrows<DomainError.Invalid> { Supplement(UUID.randomUUID(), day, 1, "") }
        assertThrows<DomainError.Invalid> { Supplement(UUID.randomUUID(), day, 1, note + "x") }
        val longest = "P".repeat(Limits.NAME)
        assertEquals(longest, Dispatch.of(pieces.orderId, ContractUnit.KIT, none, " $longest ", day, 1, "1").partner)
        assertThrows<DomainError.Invalid> { Dispatch.of(pieces.orderId, ContractUnit.KIT, none, longest + "P", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(pieces.orderId, ContractUnit.PIECE, PieceService(-1, 0), "Silva", day, 1, "1") }
        assertEquals("1.00", Dispatch.of(pieces.orderId, ContractUnit.KIT, none, "Silva", day, 1, "1").unitPrice.toString())
    }

    @Test fun balancesFollowReturnsLossesAndSupplements() {
        val open = lot(delivery(1, 3, 1), supplements = listOf(supplement(2, 2)))
        assertEquals(3, open.delivered)
        assertEquals(8L, open.withPartner)
        assertEquals(7L, open.pending)
        assertEquals(8L, open.copy(releaseOnCompletion = false).pending)
        assertEquals("4.50", open.serviceOnReturned.toString())
    }

    @Test fun aRepeatedDispatchMustCarryTheSameData() {
        val sent = lot()
        sent.requireSameAs(pieces.copy(unitPrice = Money.of(BigDecimal("1.5")), quantity = 10))
        val same = pieces.copy(quantity = 10)
        for (other in listOf(
            same.copy(orderId = UUID.randomUUID()),
            same.copy(pieceIndex = 1),
            same.copy(quantity = 9),
            same.copy(date = day.plusDays(1)),
            same.copy(partner = "Outro"),
            same.copy(unitPrice = Money.of(BigDecimal("1.51"))),
            same.copy(unit = ContractUnit.KIT),
            same.copy(stepIndex = 0),
        )) {
            conflict { sent.requireSameAs(other) }
        }
    }

    @Test fun returnsAreReplayedOrAcceptedWithinThePhysicalBalanceOfEachDay() {
        val first = delivery(2, 9, 1).copy(kitReceiptId = UUID.randomUUID())
        val lot = lot(first, supplements = listOf(supplement(3, 1)))
        assertTrue(lot.hasRecorded(first.copy(kitReceiptId = null)))
        assertFalse(lot.hasRecorded(delivery(2, 9, 1)))
        conflict { lot.hasRecorded(first.copy(kitReceiptId = null, returned = 8)) }

        lot.requireAccepts(delivery(3, 1))
        // A1-42: a recusa diz o que estava com o terceiro (o menor saldo da data em diante) ou a data do envio.
        val over = "Devolvidas e perdas passam do que estava com o terceiro na data do retorno: até "
        assertEquals(over + "1 peça", conflict { lot.requireAccepts(delivery(3, 2)) }.message)
        assertEquals(over + "0 peças", conflict { lot.requireAccepts(delivery(1, 1)) }.message)
        assertEquals(
            "A data do retorno não pode ser anterior à data do envio",
            conflict { lot().requireAccepts(delivery(-1, 1)) }.message,
        )
        lot().requireAccepts(delivery(0, 10))
        assertEquals(over + "10 peças", conflict { lot().requireAccepts(delivery(0, 10, 1)) }.message)
    }

    @Test fun theLastReturnCompletesTheContractOnTheLatestReturnDate() {
        val lot = lot(delivery(5, 6), delivery(7, 0, 1))
        assertEquals(day.plusDays(5), lot.completionOn(delivery(3, 4)))
        assertEquals(day.plusDays(6), lot.completionOn(delivery(6, 4)))
        assertNull(lot.completionOn(delivery(6, 3)))
        assertNull(lot.copy(releaseOnCompletion = false).completionOn(delivery(6, 4)))
        assertEquals(day.plusDays(1), lot().completionOn(delivery(1, 10)))
    }

    @Test fun completionUsesTheLatestOfAllEarlierReturns() {
        assertEquals(day.plusDays(8), lot(delivery(5, 3), delivery(8, 3)).completionOn(delivery(6, 4)))
        assertEquals(day.plusDays(8), lot(delivery(8, 3), delivery(5, 3)).completionOn(delivery(6, 4)))
    }

    @Test fun supplementsOnlyReplaceLossesOfCompletionContracts() {
        val known = supplement(2, 1)
        val lot = lot(delivery(1, 2, 2), supplements = listOf(known))
        assertTrue(lot.hasRecorded(known))
        assertFalse(lot.hasRecorded(supplement(2, 1)))
        conflict { lot.hasRecorded(known.copy(quantity = 2)) }

        lot.accepts(supplement(2, 1))
        assertEquals(
            "O complemento passa das perdas a repor na data dele: até 1 peça",
            conflict { lot.accepts(supplement(2, 2)) }.message,
        )
        lot(delivery(0, 0, 2)).accepts(supplement(0, 1))
        assertEquals(
            "A data do complemento não pode ser anterior à data do envio",
            conflict { lot.accepts(supplement(-1, 1)) }.message,
        )
        assertEquals(
            "Este lote não repõe perdas: o contrato paga só as peças devolvidas",
            conflict { lot.copy(releaseOnCompletion = false).accepts(supplement(2, 1)) }.message,
        )
        // R1-07: a reposição sai da fila da etapa; T1-12: sem peças esperando nela, a recusa diz que nada espera.
        assertEquals(
            "Nenhuma peça espera na etapa Pintura desta OS",
            conflict { lot.accepts(supplement(2, 1), waiting = 0) }.message,
        )
        lot.copy(stepIndex = null).requireAccepts(supplement(2, 1), order()) { error("o lote antigo não lê a fila da etapa") }
    }

    /**
     * Terceiro dia, Q1-11: 5 enviadas, 3 voltam com 1 perdida e depois 1: nada com o terceiro e a reposição impossível. "Encerrar
     * com a perda" libera o lote na data dada, paga só as 4 devolvidas e zera o pendente.
     */
    @Test fun aLotWithLossAndNothingWithThePartnerClosesPayingTheReturned() {
        val back = listOf(Delivery(id(), lotDay.plusDays(1), 3, 1, "Primeira"), Delivery(id(), lotDay.plusDays(2), 1, 0, "Segunda"))
        val open = externalLot(5, completion = true, back)
        assertEquals(0L, open.withPartner)
        assertEquals(1L, open.pending)
        val event = id()
        val closure = open.closeWithLoss(lotDay.plusDays(3), event)
        assertEquals(Closure(event, lotDay.plusDays(3), back[1].id), closure)
        // O lote encerrado volta do banco liberado na data do clique, com o encerramento e a última devolução apontados.
        val closed = open.copy(releasedOn = closure.on, releaseEvent = closure.lastReturn, closure = closure.id)
        assertTrue(closed.hasClosed(event))
        assertFalse(closed.hasClosed(id()))
        assertFalse(open.hasClosed(event))
        assertEquals(0L, closed.pending)
        assertEquals(4, closed.delivered)
        assertEquals("6.00", closed.serviceOnReturned.toString())
    }

    /** Só a devolução de peças de um lote por etapa traz peças à etapa da OS: kits, lote antigo e só perda, não. */
    @Test fun onlyPiecesReturnedFromAStepReachTheOrder() {
        val lot = externalLot(5, completion = true).copy(stepIndex = 1)
        val back = Delivery(id(), lotDay, 3, 1, "Primeira")
        val step = checkNotNull(lot.piecesIn(back))
        assertEquals(StepTarget.Piece(lot.pieceIndex, 1), step.target)
        assertEquals(listOf(0L, 3L, 0L), listOf(step.sent, step.returned, step.lost))
        assertNull(lot.piecesIn(Delivery(id(), lotDay, 0, 2, "Perdeu")))
        assertNull(lot.copy(unit = ContractUnit.KIT).piecesIn(back))
        assertNull(lot.copy(stepIndex = null).piecesIn(back))
    }

    /** O evento que libera o lote é a última devolução que trouxe peças: a perda sem peça voltando não conta. */
    @Test fun theClosureReleasesOnTheLastReturnThatBroughtPiecesBack() {
        val first = Delivery(id(), lotDay.plusDays(1), 3, 0, "Primeira")
        val onlyLoss = Delivery(id(), lotDay.plusDays(2), 0, 2, "Perdeu")
        val closure = externalLot(5, completion = true, listOf(first, onlyLoss)).closeWithLoss(lotDay.plusDays(3), id())
        assertEquals(first.id, closure.lastReturn)
    }

    @Test fun closingWithLossRefusesWhatStillNeedsTheLot() {
        val on = lotDay.plusDays(3)
        val back = Delivery(id(), lotDay.plusDays(1), 3, 1, "Primeira")
        assertEquals(
            "Ainda há peças com o terceiro: registre o retorno ou a perda antes de encerrar",
            conflict { externalLot(6, completion = true, listOf(back)).closeWithLoss(on, id()) }.message,
        )
        val allLost = externalLot(5, completion = true, listOf(Delivery(id(), lotDay, 0, 5, "Tudo perdido")))
        assertEquals("Nenhuma peça voltou: não há serviço a pagar", conflict { allLost.closeWithLoss(on, id()) }.message)
        val second = Delivery(id(), lotDay.plusDays(2), 1, 0, "Segunda")
        val open = externalLot(5, completion = true, listOf(back, second))
        val closure = open.closeWithLoss(on, id())
        val closed = open.copy(releasedOn = closure.on, releaseEvent = closure.lastReturn, closure = closure.id)
        assertEquals("Lote encerrado", conflict { closed.closeWithLoss(on, id()) }.message)
        // O lote que recebeu todas as peças já se encerra pela última devolução.
        val whole = externalLot(4, completion = true, listOf(Delivery(id(), lotDay, 4, 0, "Tudo")))
        assertEquals("Lote encerrado", conflict { whole.closeWithLoss(on, id()) }.message)
        val legacy = externalLot(5, completion = false, listOf(back, second))
        assertEquals("Este lote já paga só as peças devolvidas", conflict { legacy.closeWithLoss(on, id()) }.message)
        // Depois de encerrado, o lote não recebe retorno nem complemento.
        assertEquals("Lote encerrado", conflict { closed.accepts(supplement(4, 1)) }.message)
        assertEquals(
            "Devolvidas e perdas passam do que estava com o terceiro na data do retorno: até 0 peças",
            conflict { closed.requireAccepts(delivery(4, 1)) }.message,
        )
    }

    @Test fun onlyAnOrderPieceLinkedToTheCatalogGoesToAPartner() {
        // C4: a peça da OS precisa estar ligada a uma peça cadastrada; A1-41: não precisa de material com o nome dela.
        ReturnTarget.requireRegistered("Casinha", UUID.randomUUID())
        assertEquals(
            "A peça Roda desta OS não está ligada a uma peça cadastrada: só peças do cadastro vão a terceiros",
            conflict { ReturnTarget.requireRegistered("Roda", null) }.message,
        )
    }

    @Test fun externalLotKeepsPhysicalBalanceOnEveryDayAndReleasesOnCompletion() {
        val loss = Delivery(id(), lotDay.plusDays(2), 0, 2, "Quebra")
        val open = externalLot(10, completion = true, listOf(Delivery(id(), lotDay.plusDays(1), 6, 0, "Parcial"), loss))
        assertEquals(6, open.delivered)
        assertEquals(4L, open.pending)
        assertEquals(2L, open.withPartner)
        assertEquals("9.00", open.serviceOnReturned.toString())
        assertThrows<DomainError.Conflict> { open.requireAccepts(Delivery(id(), lotDay.plusDays(3), 3, 0, "Excesso")) }
        assertThrows<DomainError.Conflict> { open.requireAccepts(Delivery(id(), lotDay.minusDays(1), 1, 0, "Antes do envio")) }

        val supplement = Supplement(id(), lotDay.plusDays(3), 2, "Reposição")
        open.accepts(supplement)
        assertThrows<DomainError.Conflict> { open.accepts(supplement.copy(id = id(), quantity = 3)) }
        assertThrows<DomainError.Conflict> { externalLot(10, completion = false).accepts(supplement) }

        val refilled = open.copy(supplements = listOf(supplement))
        val last = Delivery(id(), lotDay.plusDays(4), 4, 0, "Final")
        refilled.requireAccepts(last)
        assertEquals(lotDay.plusDays(4), refilled.completionOn(last))
        assertNull(externalLot(10, completion = false).completionOn(Delivery(id(), lotDay, 10, 0, "Tudo")))
    }

    @Test fun externalLotReplaysOnlyIdenticalRecords() {
        val delivery = Delivery(id(), lotDay, 1, 0, "Volta")
        val recorded = externalLot(5, completion = true, listOf(delivery.copy(kitReceiptId = id())))
        assertTrue(recorded.hasRecorded(delivery))
        assertFalse(recorded.hasRecorded(delivery.copy(id = id())))
        assertThrows<DomainError.Conflict> { recorded.hasRecorded(delivery.copy(returned = 2)) }
        assertThrows<DomainError.Invalid> { Delivery(id(), lotDay, 0, 0, "Nada") }
        assertThrows<DomainError.Invalid> { Supplement(id(), lotDay, 1, "") }
    }

    @Test fun dispatchValidatesPartnerPriceAndPiece() {
        val order = id()
        val kit = Dispatch.of(order, ContractUnit.KIT, PieceService(3, 0), " Montadora ", lotDay, 5, "2.5")
        assertEquals(-1, kit.pieceIndex)
        assertEquals("Montadora", kit.partner)
        assertEquals("2.50", kit.unitPrice.toString())
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, none, "Pintora", lotDay, 5, "1") }
        fun partner(size: Int) = Dispatch.of(order, ContractUnit.KIT, none, "M".repeat(size), lotDay, 5, "1").partner.length
        for (size in listOf(1, 160)) assertEquals(size, partner(size))
        assertThrows<DomainError.Invalid> { partner(161) }
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, PieceService(0, 0), "Pintora", lotDay, 5, "1.001") }
        val piece = Dispatch.of(order, ContractUnit.PIECE, PieceService(0, 0), "Pintora", lotDay, 5, "1.5")
        val stored = externalLot(5, completion = true).copy(orderId = order, stepIndex = 0)
        stored.requireSameAs(piece)
        assertThrows<DomainError.Conflict> { stored.requireSameAs(piece.copy(quantity = 6)) }
    }

    @Test fun pieceContractRequiresAnExistingPiece() {
        assertThrows<DomainError.Invalid> {
            Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, PieceService(-1, 0), "Pintora", LocalDate.parse("2026-11-02"), 5, "1")
        }
    }

    @Test fun returnsAndSupplementsNeedNoteAndQuantity() {
        val day = LocalDate.parse("2026-11-02")
        val long = "x".repeat(501)
        for (invalid in listOf(
            { Delivery(UUID.randomUUID(), day, 1, 0, long) },
            { Delivery(UUID.randomUUID(), day, -1, 2, "Retorno") },
            { Delivery(UUID.randomUUID(), day, 2, -1, "Retorno") },
            { Delivery(UUID.randomUUID(), day, 0, 0, "Retorno") },
            { Supplement(UUID.randomUUID(), day, 1, long) },
            { Supplement(UUID.randomUUID(), day, 0, "Complemento") },
        )) {
            assertThrows<DomainError.Invalid> { invalid() }
        }
    }

    /** Auditoria de UI: o lote está aberto até a primeira peça voltar, parcial até nada mais ser esperado, e então encerrado. */
    @Test fun theLotStateFollowsWhatIsStillExpected() {
        fun back(returned: Int, lost: Int) = Delivery(id(), lotDay.plusDays(1), returned, lost, "Retorno")
        fun state(vararg deliveries: Delivery) = externalLot(5, completion = true, deliveries.toList()).state
        assertEquals(LotState.OPEN, state())
        assertEquals(LotState.OPEN, state(back(0, 2)))
        assertEquals(LotState.PARTIAL, state(back(3, 0)))
        assertEquals(LotState.PARTIAL, state(back(4, 1)))
        assertEquals(LotState.CLOSED, state(back(5, 0)))
        assertEquals(LotState.entries, LotState.entries.map { LotState.parse(it.key) })
        assertEquals("Situação do lote inválida", assertThrows<DomainError.Invalid> { LotState.parse("aberto") }.message)
    }
}
