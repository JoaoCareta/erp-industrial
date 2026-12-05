package erp

import erp.access.api.Permission
import erp.access.domain.AdminProfile
import erp.access.domain.ProfileInput
import erp.access.domain.SectorInput
import erp.costs.domain.CostFields
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InternalCost
import erp.costs.domain.LotUse
import erp.costs.domain.RoutedMaterial
import erp.costs.domain.StageRate
import erp.dashboard.domain.ManagementMetric
import erp.dashboard.domain.ShiftEventKind
import erp.dashboard.domain.ShiftPeriod
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.Supplement
import erp.planning.domain.PartBalance
import erp.planning.domain.PartEvent
import erp.planning.domain.PartLedger
import erp.planning.domain.PartMove
import erp.planning.domain.PartMoveKind
import erp.production.api.OrderPiece
import erp.production.api.StageReport
import erp.production.domain.ProductionOrder
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.purchasing.api.PriceMethod
import erp.purchasing.domain.Purchase
import erp.purchasing.domain.PurchaseMath
import erp.purchasing.domain.PurchaseOrder
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.stored
import erp.stock.domain.OpeningCost
import erp.stock.domain.StockAccount
import erp.stock.domain.listedAccounts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@Tag("unit")
class DomainRulesTest {
    private fun id() = UUID.randomUUID()
    private val day = LocalDate.parse("2026-11-02")

    private fun lot(
        quantity: Int,
        completion: Boolean,
        deliveries: List<Delivery> = emptyList(),
        supplements: List<Supplement> = emptyList(),
    ) = ExternalLot(
        id = id(), orderId = id(), pieceIndex = 0, partner = "Pintora", date = day, quantity = quantity,
        unitPrice = Money.of("1.50".toBigDecimal()), unit = ContractUnit.PIECE, releasedOn = null, deliveries = deliveries,
        supplements = supplements, lotNumber = 1, releaseOnCompletion = completion,
    )

    @Test fun externalLotKeepsPhysicalBalanceOnEveryDayAndReleasesOnCompletion() {
        val loss = Delivery(id(), day.plusDays(2), 0, 2, "Quebra")
        val open = lot(10, completion = true, listOf(Delivery(id(), day.plusDays(1), 6, 0, "Parcial"), loss))
        assertEquals(6, open.delivered)
        assertEquals(4L, open.pending)
        assertEquals(2L, open.withPartner)
        assertEquals("9.00", open.serviceOnReturned.toString())
        assertThrows<DomainError.Conflict> { open.requireAccepts(Delivery(id(), day.plusDays(3), 3, 0, "Excesso")) }
        assertThrows<DomainError.Conflict> { open.requireAccepts(Delivery(id(), day.minusDays(1), 1, 0, "Antes do envio")) }

        val supplement = Supplement(id(), day.plusDays(3), 2, "Reposição")
        open.requireAccepts(supplement)
        assertThrows<DomainError.Conflict> { open.requireAccepts(supplement.copy(id = id(), quantity = 3)) }
        assertThrows<DomainError.Conflict> { lot(10, completion = false).requireAccepts(supplement) }

        val refilled = open.copy(supplements = listOf(supplement))
        val last = Delivery(id(), day.plusDays(4), 4, 0, "Final")
        refilled.requireAccepts(last)
        assertEquals(day.plusDays(4), refilled.completionOn(last))
        assertNull(lot(10, completion = false).completionOn(Delivery(id(), day, 10, 0, "Tudo")))
    }

    @Test fun externalLotReplaysOnlyIdenticalRecords() {
        val delivery = Delivery(id(), day, 1, 0, "Volta")
        val recorded = lot(5, completion = true, listOf(delivery.copy(kitReceiptId = id())))
        assertTrue(recorded.hasRecorded(delivery))
        assertFalse(recorded.hasRecorded(delivery.copy(id = id())))
        assertThrows<DomainError.Conflict> { recorded.hasRecorded(delivery.copy(returned = 2)) }
        assertThrows<DomainError.Invalid> { Delivery(id(), day, 0, 0, "Nada") }
        assertThrows<DomainError.Invalid> { Supplement(id(), day, 1, "") }
    }

    @Test fun dispatchValidatesPartnerPriceAndPiece() {
        val order = id()
        val kit = Dispatch.of(order, ContractUnit.KIT, 3, " Montadora ", day, 5, "2.5")
        assertEquals(-1, kit.pieceIndex)
        assertEquals("Montadora", kit.partner)
        assertEquals("2.50", kit.unitPrice.toString())
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, null, "Pintora", day, 5, "1") }
        fun partner(size: Int) = Dispatch.of(order, ContractUnit.KIT, 3, "M".repeat(size), day, 5, "1").partner.length
        for (size in listOf(1, 160)) assertEquals(size, partner(size))
        assertThrows<DomainError.Invalid> { partner(161) }
        assertThrows<DomainError.Invalid> { Dispatch.of(order, ContractUnit.PIECE, 0, "Pintora", day, 5, "1.001") }
        val piece = Dispatch.of(order, ContractUnit.PIECE, 0, "Pintora", day, 5, "1.5")
        val stored = lot(5, completion = true).copy(orderId = order)
        stored.requireSameAs(piece)
        assertThrows<DomainError.Conflict> { stored.requireSameAs(piece.copy(quantity = 6)) }
    }

    @Test fun shiftPeriodUsesThePlantCalendarOrALegacyOffset() {
        val saoPaulo = ShiftPeriod.of(day, day, null) { ZoneId.of("America/Sao_Paulo") }
        assertEquals(LocalDateTime.parse("2026-11-02T03:00"), saoPaulo.start)
        assertEquals(LocalDateTime.parse("2026-11-03T03:00"), saoPaulo.end)
        assertEquals("2026-11-02T00:30-03:00", saoPaulo.local(LocalDateTime.parse("2026-11-02T03:30")))
        assertEquals(LocalDateTime.parse("2026-11-02T01:00"), ShiftPeriod.of(day, day, -60) { error("calendário não usado") }.start)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, 1081) { ZoneId.of("UTC") } }
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day, -1081) { ZoneId.of("UTC") } }
        for (limit in listOf(1080, -1080)) assertEquals(day, ShiftPeriod.of(day, day, limit) { error("calendário não usado") }.from)
        assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.minusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals(Permission.SALES_OPEN, ManagementMetric.parse("sales")?.readAction)
        assertEquals(listOf(Permission.DASHBOARD_PRICES, Permission.DASHBOARD_COSTS), ManagementMetric.entries.map { it.dashboardField })
        assertNull(ManagementMetric.parse("stock"))
        assertEquals(listOf("sales", "outsourcing"), ManagementMetric.entries.map { it.toString() })
        assertEquals(listOf("order", "stage", "finished", "sale", "purchase"), ShiftEventKind.entries.map { it.toString() })
        assertEquals(ShiftEventKind.STAGE, stored<ShiftEventKind>(ShiftEventKind.STAGE.key))
    }

    /** Caracterização (Fase 0): o servidor recusa o período do painel acima de 1 ano, como a tela. */
    @Test fun shiftPeriodLastsAtMostOneYear() {
        assertEquals(day.plusYears(1), ShiftPeriod.of(day, day.plusYears(1), null) { ZoneId.of("UTC") }.until)
        val error = assertThrows<DomainError.Invalid> { ShiftPeriod.of(day, day.plusYears(1).plusDays(1), null) { ZoneId.of("UTC") } }
        assertEquals("O período máximo é de 1 ano", error.message)
    }

    @Test fun internalCostSpreadsTheFinalTotalOverApprovedUnits() {
        val basis = InternalCost("1.25".toBigDecimal(), "Ensaio", null)
        val uses = listOf(LotUse(id(), id(), id(), Quantity.of("3".toBigDecimal())))
        val provisional = InternalCost.value(basis, 10, 2, uses)
        assertEquals("12.50", provisional.provisionalValue)
        assertEquals("3.75", provisional.consumptions.single().value)
        assertEquals("8.75", provisional.remainingValue)

        val closed = InternalCost.value(basis.copy(total = Money.of("20".toBigDecimal())), 10, 2, uses)
        assertEquals("2.00", closed.finalUnitCost)
        assertEquals("6.00", closed.consumptions.single().value)
        assertEquals("2.25", closed.consumptions.single().adjustment)
        assertEquals("0.00", closed.lossValue)
        assertEquals("20.00", InternalCost.value(basis.copy(total = Money.of("20".toBigDecimal())), 0, 4, emptyList()).lossValue)

        assertTrue(basis.finalizes(Money.of(BigDecimal.TEN)))
        assertFalse(basis.copy(total = Money.of(BigDecimal.TEN)).finalizes(Money.of("10.0".toBigDecimal())))
        assertThrows<DomainError.Conflict> { basis.copy(total = Money.of(BigDecimal.TEN)).finalizes(Money.of(BigDecimal.ONE)) }
        assertThrows<DomainError.Invalid> { InternalCost.total("1.234") }
        assertThrows<DomainError.Invalid> { InternalCost.total(null) }
        assertThrows<DomainError.Conflict> { basis.requireSameEstimate("1.26".toBigDecimal(), "Ensaio") }
    }

    @Test fun quoteLeavesThePriceOpenWithoutPurchasesAndRejectsFullDeductions() {
        val material = RoutedMaterial(id(), "MDF", "PL", Quantity.of("0.5".toBigDecimal()))
        val estimate = Estimate("average", listOf(StageRate("Corte", rate = "60")), "1", "Loja", "10", "5", "5")
        val minutes = mapOf("Corte" to "3".toBigDecimal())
        val open = CostSimulation.quote(listOf(material), listOf("Corte"), minutes, estimate, emptyMap(), CostFields.ALL)
        assertNull(open.price)
        assertEquals("3.00", open.labor)
        val priced = CostSimulation.quote(
            listOf(material),
            listOf("Corte"),
            minutes,
            estimate,
            mapOf(material.materialId to BigDecimal.TEN),
            CostFields.ALL,
        )
        assertEquals("9.00", priced.direct)
        assertEquals("11.25", priced.price)
        assertThrows<DomainError.Invalid> {
            CostSimulation.quote(listOf(material), listOf("Corte", "Pintura"), minutes, estimate, emptyMap(), CostFields.ALL)
        }
        assertThrows<DomainError.Invalid> {
            CostSimulation.quote(listOf(material), listOf("Corte"), minutes, estimate.copy(margin = "85"), emptyMap(), CostFields.ALL)
        }
    }

    @Test fun purchasePricesUseTheNewestOrTheWeightedAverage() {
        val material = id()
        fun purchase(quantity: String, amount: String, date: String) = Purchase(
            id(), material, id(),
            Quantity.of(
                quantity.toBigDecimal(),
            ),
            Money.of(amount.toBigDecimal()), LocalDate.parse(date), "Madeireira", id(), id(), false,
        )
        val rows = listOf(purchase("6", "84.00", "2026-11-27"), purchase("2", "20.00", "2026-11-26"))
        assertEquals(0, "14".toBigDecimal().compareTo(PurchaseMath.unitCosts(rows, PriceMethod.LAST).getValue(material)))
        assertEquals(0, "13".toBigDecimal().compareTo(PurchaseMath.unitCosts(rows, PriceMethod.AVERAGE).getValue(material)))
        val summary = PurchaseMath.summary(rows)
        assertEquals("104.00", summary.amount.toString())
        assertEquals("13.00", summary.average.toString())
        assertEquals("14.00", summary.last.toString())
        assertNull(PurchaseMath.summary(emptyList()).average)

        val order = PurchaseOrder.of(rows[0].id, material, rows[0].unitId, "6".toBigDecimal(), "84", rows[0].date, " Madeireira ")
        order.requireSameAs(rows[0])
        assertThrows<DomainError.Conflict> { order.copy(supplier = "Outra").requireSameAs(rows[0]) }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1.234", day, "X") }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "100000000000.01", day, "X") }
        PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "100000000000", day, "X")
        for (size in listOf(1, 160)) {
            assertEquals(size, PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1", day, "X".repeat(size)).supplier.length)
        }
        assertThrows<DomainError.Invalid> { PurchaseOrder.of(id(), material, id(), BigDecimal.ONE, "1", day, "X".repeat(161)) }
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

    @Test fun stageLossLeavesTheStepWithoutReachingTheNextOne() {
        val now = Instant.parse("2026-12-02T12:00:00Z")
        val order = ProductionOrder(
            id(), 2, id(), "VN1", "Vila", 1, 150, now, now,
            listOf(OrderPiece("Casinha Branca", 2, listOf("Corte Laser", "Limpeza"))), emptyList(),
        )
        val cut = StageReport(id(), 0, 0, 60, null, "Operador", now, lost = 4)
        val execution = RoutingProgress.of(order, listOf(cut))
        val (laser, cleaning) = execution.pieces.single().steps
        assertEquals("236", laser.available)
        assertEquals("4", laser.lost)
        assertEquals("60", cleaning.available)
        assertTrue(RoutingProgress.accepts(order, execution, id(), StageCommand(0, 1, 0, null, lost = 60)))
        val over = assertThrows<DomainError.Conflict> {
            RoutingProgress.accepts(order, execution, id(), StageCommand(0, 1, 50, null, lost = 11))
        }
        assertEquals("Peças concluídas e perdidas acima do saldo disponível nesta etapa (60)", over.message)
        for (bad in listOf(StageCommand(0, 1, 0, null), StageCommand(0, 1, -1, null, lost = 2), StageCommand(0, 1, 2, null, lost = -1))) {
            assertThrows<DomainError.Invalid> { RoutingProgress.accepts(order, execution, id(), bad) }
        }
        for (missing in listOf(StageCommand(1, 0, 1, null), StageCommand(0, 2, 1, null))) {
            assertThrows<DomainError> { RoutingProgress.accepts(order, execution, id(), missing) }
        }
        assertThrows<DomainError.Conflict> {
            RoutingProgress.accepts(order, execution, cut.requestId, StageCommand(0, 0, 60, null, lost = 0))
        }
    }

    @Test fun profileNeedsNameScopeAndKnownKeysAndReplaysOnlyAnUntouchedCopy() {
        val input = ProfileInput(" Vendas ", " Consulta ", "unit", setOf("orders.open"))
        input.validate()
        for (bad in listOf(
            input.copy(name = " "),
            input.copy(name = "x".repeat(129)),
            input.copy(description = "x".repeat(256)),
            input.copy(scope = "plant"),
            input.copy(rights = setOf("admin.open")),
        )) {
            assertThrows<DomainError> { bad.validate() }
        }
        val stored = AdminProfile(id(), "Vendas", "Consulta", "unit", setOf("orders.open"), 1)
        assertTrue(stored.replays(input))
        assertFalse(stored.copy(revision = 2).replays(input))
        assertFalse(stored.replays(input.copy(name = "Outro")))
        assertFalse(stored.replays(input.copy(description = "Outra")))
        assertFalse(stored.replays(input.copy(scope = "sectors")))
        assertFalse(stored.replays(input.copy(rights = emptySet())))
    }

    @Test fun sectorCodeComesFromTheNameWithoutAccentsOrSpaces() {
        assertEquals("corte-laser", SectorInput("  Corte Laser ").id)
        assertEquals("producao-pintura", SectorInput("Produção / Pintura").id)
        SectorInput("Pintura").validate()
        SectorInput("P").validate()
        SectorInput("p".repeat(128)).validate()
        assertThrows<DomainError> { SectorInput("p".repeat(129)).validate() }
        assertThrows<DomainError> { SectorInput(" ").validate() }
        assertThrows<DomainError> { SectorInput("***").validate() }
        assertThrows<DomainError> { SectorInput("a".repeat(129)).validate() }
    }

    @Test fun openingCostKeepsCentsAndSkipsTheValueAlreadyStored() {
        assertEquals(Money.of("35.9".toBigDecimal()), OpeningCost.change(null, "35.9"))
        assertEquals(Money.of("36".toBigDecimal()), OpeningCost.change("35.90".toBigDecimal(), "36"))
        assertEquals(Money.ZERO, OpeningCost.change(null, "0"))
        assertNull(OpeningCost.change("35.90".toBigDecimal(), "35.9"))
        for (text in listOf("35.901", "-1", "", "1e3", "1000000000.01")) {
            assertThrows<DomainError>(text) { OpeningCost.change(null, text) }
        }
    }

    @Test fun aPurchasePricesTheMaterialBeforeItsOpeningCost() {
        val (bought, opened, missing) = List(3) { id() }
        val prices = CostSimulation.prices(
            mapOf(bought to "14".toBigDecimal()),
            mapOf(bought to "9.00".toBigDecimal(), opened to "35.90".toBigDecimal()),
        )
        assertEquals(mapOf(bought to "14".toBigDecimal(), opened to "35.90".toBigDecimal()), prices)
        assertNull(prices[missing])
    }
}
