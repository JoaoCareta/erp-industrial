package erp

import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.OrderView
import erp.shared.kernel.DomainError
import erp.shared.kernel.Limits
import erp.shared.kernel.Money
import erp.shared.kernel.UnitCost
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
    private val pieces = Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, 0, "Pintura Silva", day, 5, "1.50")
    private val kits = Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, null, "Montagem Lima", day, 5, "3")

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
                """"releaseOnCompletion":true,"target":{"material":"$key","unit":"$key"},""" +
                """"delivered":6,"pending":4,"serviceOnReturned":"9.00","withPartner":4}""",
            json.writeValueAsString(completion),
        )
        val physical = completion.copy(releasedOn = null, supplements = emptyList(), releaseOnCompletion = false, target = null)
        assertEquals(
            head + """"releasedOn":null,""" + returned + """"supplements":[],"lotNumber":3,"releaseOnCompletion":false,"target":null,""" +
                """"delivered":6,"pending":3,"serviceOnReturned":"9.00","withPartner":3}""",
            json.writeValueAsString(physical),
        )
        assertEquals("kit", ContractUnit.KIT.toString())
    }

    @Test fun dispatchFitsTheReleasedOrderCapacity() {
        pieces.requireFits(released = true, producesIntermediate = false, capacity = 5)
        pieces.requireFits(released = true, producesIntermediate = true, capacity = 5)
        kits.requireFits(released = true, producesIntermediate = false, capacity = 5)
        // A1-42: cada recusa diz o motivo e o limite.
        assertEquals(
            "A OS não está liberada: só OS liberada envia a terceiros",
            conflict { pieces.requireFits(released = false, producesIntermediate = false, capacity = 5) }.message,
        )
        assertEquals(
            "Quantidade acima do que a OS ainda pode mandar a terceiros: até 4 peças",
            conflict { pieces.requireFits(released = true, producesIntermediate = false, capacity = 4) }.message,
        )
        assertEquals(
            "Quantidade acima do que a OS ainda pode mandar a terceiros: até 1 kit",
            conflict { kits.requireFits(released = true, producesIntermediate = false, capacity = 1) }.message,
        )
        assertEquals(
            "A OS de subproduto não produz kits: envie as peças dela por peça",
            conflict { kits.requireFits(released = true, producesIntermediate = true, capacity = 5) }.message,
        )
        assertEquals(-1, kits.pieceIndex)
        assertEquals(ContractUnit.KIT, ContractUnit.parse("kit"))
        assertEquals("Unidade de contrato inválida", assertThrows<DomainError.Invalid> { ContractUnit.parse("box") }.message)
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, null, "Silva", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, null, " ", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, null, "Silva", day, 1, "1.234") }
        assertThrows<DomainError.Invalid> { Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, null, "Silva", day, 1, "1000000000.01") }
        Dispatch.of(UUID.randomUUID(), ContractUnit.KIT, null, "Silva", day, 1, "1000000000")
    }

    private fun order(status: OrderStatus = OrderStatus.RELEASED, output: OrderOutput? = null) = OrderView(
        id = pieces.orderId, number = 7, productId = id(), productCode = "K1", productName = "Kit Casinha", version = 1, quantity = 4,
        createdAt = Instant.EPOCH, releasedAt = Instant.EPOCH, pieces = listOf(OrderPiece("Roda", 3, emptyList(), id())),
        materials = emptyList(), output = output, status = status,
    )

    @Test fun thePieceOfTheOrderGoesOrTheKitsDo() {
        val order = order()
        assertEquals(order.pieces[0], pieces.piece(order))
        assertEquals("Roda", pieces.name(order))
        assertNull(kits.piece(order))
        assertEquals("Kit Casinha", kits.name(order))
        val missing = assertThrows<DomainError.Invalid> { pieces.copy(pieceIndex = 1).piece(order) }
        assertEquals("Peça ausente da OS", missing.message)
    }

    @Test fun theOrderSendsWhatItStillHasDiscountingWhatIsWithPartners() {
        val unread = { error("só os kits leem o saldo a receber") }
        // Peças: as de todos os kits (4 × 3 = 12) menos as que estão com terceiros.
        pieces.requireFits(order(), unread) { 7 }
        conflict { pieces.requireFits(order(), unread) { 8 } }
        kits.requireFits(order(), { 9 }) { 4 }
        conflict { kits.requireFits(order(), { 9 }) { 5 } }
        conflict { kits.requireFits(order(output = OrderOutput(id(), "M1", "Meio", id(), "un")), { 9 }) { 0 } }
        conflict { pieces.requireFits(order(OrderStatus.DRAFT), unread) { 0 } }
    }

    @Test fun theReturnEntersTheMaterialOrTheOrderKits() {
        val target = ReturnTarget(id(), id())
        val piecesLot = lot().copy(target = target)
        assertEquals(target, piecesLot.stocking(delivery(0, 2)))
        assertNull(piecesLot.stocking(delivery(0, 0, 1)))
        assertNull(piecesLot.copy(target = null).stocking(delivery(0, 2)))
        assertNull(piecesLot.kitsIn(delivery(0, 2)))
        val kitsLot = lot().copy(unit = ContractUnit.KIT, pieceIndex = -1, target = target)
        assertNull(kitsLot.stocking(delivery(0, 2)))
        assertEquals(2, kitsLot.kitsIn(delivery(0, 2)))
        assertNull(kitsLot.kitsIn(delivery(0, 0, 1)))
    }

    private fun lot(vararg deliveries: Delivery, supplements: List<Supplement> = emptyList(), completion: Boolean = true) = ExternalLot(
        UUID.randomUUID(), pieces.orderId, 0, "Pintura Silva", day, 10, Money.of(BigDecimal("1.50")), ContractUnit.PIECE, null,
        deliveries.toList(), supplements, 1, completion,
    )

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
        assertEquals(longest, Dispatch.of(pieces.orderId, ContractUnit.KIT, null, " $longest ", day, 1, "1").partner)
        assertThrows<DomainError.Invalid> { Dispatch.of(pieces.orderId, ContractUnit.KIT, null, longest + "P", day, 1, "1") }
        assertThrows<DomainError.Invalid> { Dispatch.of(pieces.orderId, ContractUnit.PIECE, -1, "Silva", day, 1, "1") }
        assertEquals("1.00", Dispatch.of(pieces.orderId, ContractUnit.KIT, null, "Silva", day, 1, "1").unitPrice.toString())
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

        lot.requireAccepts(supplement(2, 1))
        assertEquals(
            "O complemento passa das perdas a repor na data dele: até 1 peça",
            conflict { lot.requireAccepts(supplement(2, 2)) }.message,
        )
        lot(delivery(0, 0, 2)).requireAccepts(supplement(0, 1))
        assertEquals(
            "A data do complemento não pode ser anterior à data do envio",
            conflict { lot.requireAccepts(supplement(-1, 1)) }.message,
        )
        assertEquals(
            "Este lote não repõe perdas: o contrato paga só as peças devolvidas",
            conflict { lot.copy(releaseOnCompletion = false).requireAccepts(supplement(2, 1)) }.message,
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

    @Test fun returnedPiecesEnterThePartStockOfTheRegisteredPiece() {
        // A1-41: sem material fixado no envio, as peças devolvidas vão à peça cadastrada da OS; o lote antigo segue no material.
        val view = order()
        val returned = delivery(0, 2)
        val parts = checkNotNull(lot().partsIn(returned, view))
        val fields = with(parts) { listOf(request, orderId, partId, stage, quantity, unitCost) }
        assertEquals(listOf(returned.id, pieces.orderId, view.pieces.single().partId, null, 2, UnitCost.of(BigDecimal("1.50"))), fields)
        assertNull(lot().partsIn(delivery(0, 0, 1), view))
        assertNull(lot().copy(target = ReturnTarget(id(), id())).partsIn(returned, view))
        assertNull(lot().copy(unit = ContractUnit.KIT, pieceIndex = -1).partsIn(returned, view))
        assertEquals("Lote 1 · Pintura Silva", lot().returnReason())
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
        open.requireAccepts(supplement)
        assertThrows<DomainError.Conflict> { open.requireAccepts(supplement.copy(id = id(), quantity = 3)) }
        assertThrows<DomainError.Conflict> { externalLot(10, completion = false).requireAccepts(supplement) }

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
        val kit = Dispatch.of(order, ContractUnit.KIT, 3, " Montadora ", lotDay, 5, "2.5")
        assertEquals(-1, kit.pieceIndex)
        assertEquals("Montadora", kit.partner)
        assertEquals("2.50", kit.unitPrice.toString())
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, null, "Pintora", lotDay, 5, "1") }
        fun partner(size: Int) = Dispatch.of(order, ContractUnit.KIT, 3, "M".repeat(size), lotDay, 5, "1").partner.length
        for (size in listOf(1, 160)) assertEquals(size, partner(size))
        assertThrows<DomainError.Invalid> { partner(161) }
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, 0, "Pintora", lotDay, 5, "1.001") }
        val piece = Dispatch.of(order, ContractUnit.PIECE, 0, "Pintora", lotDay, 5, "1.5")
        val stored = externalLot(5, completion = true).copy(orderId = order)
        stored.requireSameAs(piece)
        assertThrows<DomainError.Conflict> { stored.requireSameAs(piece.copy(quantity = 6)) }
    }

    @Test fun pieceContractRequiresAnExistingPiece() {
        assertThrows<DomainError.Invalid> {
            Dispatch.of(UUID.randomUUID(), ContractUnit.PIECE, -1, "Pintora", LocalDate.parse("2026-11-02"), 5, "1")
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
}
