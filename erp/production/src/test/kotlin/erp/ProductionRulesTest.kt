package erp

import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.engineering.api.PublishedCut
import erp.production.api.FinishedBalance
import erp.production.api.MaterialShortage
import erp.production.api.OrderBundleLine
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.OrderStatus
import erp.production.api.PartnerStep
import erp.production.domain.Closure
import erp.production.domain.ClosureCost
import erp.production.domain.ClosureMaterials
import erp.production.domain.Consumption
import erp.production.domain.IntermediateCheck
import erp.production.domain.KitCheck
import erp.production.domain.KitRecount
import erp.production.domain.MaterialAvailability
import erp.production.domain.MaterialNeed
import erp.production.domain.OrderFilter
import erp.production.domain.PartNeeds
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.ReceiptRevision
import erp.production.domain.RecountState
import erp.production.domain.ReportMaterial
import erp.production.domain.RoutingProgress
import erp.production.domain.SeparatedKits
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StepTotal
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.StepTarget
import erp.shared.kernel.UnitCost
import erp.stock.api.KitBalance
import erp.stock.api.Separation
import erp.stock.api.production.StockPart
import erp.stock.api.production.WaitingReservation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Ciclo da OS, conferência de kits e de intermediários e recontagem, sem banco. */
@Tag("unit")
class ProductionRulesTest {
    private fun id() = UUID.randomUUID()
    private fun q(text: String) = Quantity.of(text.toBigDecimal())
    private val now = Instant.parse("2026-12-02T12:00:00Z")
    private val output = OrderOutput(UUID.randomUUID(), "MDF-C", "MDF cortado", UUID.randomUUID(), "UN")
    private val draft = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "VN1", "Vila", 1, 10, now, null,
        listOf(OrderPiece("Casinha", 2, listOf(RouteStep("Corte")))), emptyList(),
    )
    private val released = draft.copy(releasedAt = now)
    private val intermediate = released.copy(output = output)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    @Test fun theBalanceOfAnOrderLeavesOutReceivedLostAndPartnerKits() {
        val ten = Quantity.of(BigDecimal.TEN)
        assertEquals(FinishedBalance(6, 3, ten, 1, false), ReceiptPolicy.balance(10, 6, ten, 1))
        assertEquals(FinishedBalance(12, 0, ten, 0, false), ReceiptPolicy.balance(10, 12, ten, 0))
        assertEquals(7L, released.receivable(withPartners = 3))
    }

    @Test fun statusFollowsReleaseAndClosure() {
        assertEquals(OrderStatus.DRAFT, draft.status)
        assertEquals(OrderStatus.RELEASED, released.status)
        assertEquals(OrderStatus.CLOSED, released.copy(closedAt = now).status)
        assertFalse(released.producesIntermediate)
        assertTrue(intermediate.producesIntermediate)
        assertEquals(OrderStatus.RELEASED, released.view().status)
        val closed = intermediate.copy(closedAt = now, closureReason = "Lote concluído")
        assertEquals(listOf("VN1", "Lote concluído", output), listOf(closed.productCode, closed.closureReason, closed.output))
    }

    /** Só a OS liberada se encerra: a encerrada sem liberação não existe, nem pela cópia de um rascunho. */
    @Test fun aClosedOrderWasReleasedBefore() {
        assertThrows<IllegalStateException> { draft.copy(closedAt = now) }
        assertThrows<IllegalStateException> { released.copy(closedAt = now, releasedAt = null) }
    }

    @Test fun creationKeyRepeatsOnlyWithTheSameProductVersionAndBatch() {
        released.requireCreatedWith(released.productId, 1, 10)
        conflict { released.requireCreatedWith(UUID.randomUUID(), 1, 10) }
        conflict { released.requireCreatedWith(released.productId, 2, 10) }
        conflict { released.requireCreatedWith(released.productId, 1, 11) }
    }

    @Test fun closingNeedsAReleasedOrderWithNothingAtPartners() {
        val closure = Closure("Lote concluído", emptyMap(), null)
        assertTrue(released.inWork().close(closure, null, 0))
        conflict { released.copy(closedAt = now).inWork().close(closure, null, 0) }
        conflict { draft.inWork().close(closure, null, 0) }
        conflict { released.inWork().close(closure, null, 1) }
        assertTrue(intermediate.inWork().close(closure.copy(totalCost = Money.of(BigDecimal.TEN)), null, 0))
    }

    /** A repetição compara o motivo, as perdas e o custo pelo valor; sem o custo informado, só o motivo e as perdas. */
    @Test fun aRepeatedClosureMustCarryTheSameData() {
        val material = id()
        val closed = intermediate.copy(closedAt = now, closureReason = "Lote concluído")
        val recorded = Closure("Lote concluído", mapOf(material to q("2.000000")), Money.of(BigDecimal.TEN))
        val same = Closure("Lote concluído", mapOf(material to q("2")), Money.of("10.00".toBigDecimal()))
        assertFalse(closed.inWork().close(same, recorded, 0))
        assertFalse(closed.inWork().close(same.copy(totalCost = null), recorded, 0))
        val others = listOf(
            same.copy(reason = "Outro"),
            same.copy(losses = emptyMap()),
            same.copy(losses = mapOf(material to q("3"))),
            same.copy(losses = mapOf(id() to q("2"))),
            same.copy(totalCost = Money.of("10.01".toBigDecimal())),
        )
        for (other in others) {
            assertEquals("Esta OS já foi encerrada com outros dados", conflict { closed.inWork().close(other, recorded, 0) }.message)
        }
        conflict { closed.inWork().close(same, recorded.copy(totalCost = null), 0) }
    }

    /**
     * Volta ao 10/10, 1.6 e 5.3: o intermediário grava o custo final ao encerrar, só quem vê o custo das OS o informa, e
     * ele segue para Custos já como dinheiro, até o teto de documento.
     */
    @Test fun onlyWhoSeesOrderCostsClosesAnIntermediate() {
        fun reading(costs: Boolean) = RecordScope(GroupId("g"), true, emptySet(), false) { field, _ ->
            costs && field == Permission.ORDERS_COSTS.key
        }
        val sees = reading(costs = true)
        assertEquals(Money.of("12.30".toBigDecimal()), intermediate.finalCost(sees, "12.3"))
        assertEquals("100000000000.00", intermediate.finalCost(sees, "100000000000").toString())
        for (bad in listOf("1.234", "100000000000.01")) {
            assertEquals(
                "Informe o custo total apurado da OS em reais, até R$ 100 bilhões",
                assertThrows<DomainError.Invalid> { intermediate.finalCost(sees, bad) }.message,
            )
        }
        // Dia na fábrica, A2-23: sem o valor, o ERP calcula ([ClosureCost]); quem não vê custos encerra sem informá-lo.
        assertNull(intermediate.finalCost(sees, null))
        assertNull(intermediate.finalCost(reading(costs = false), null))
        assertThrows<DomainError.Forbidden> { intermediate.finalCost(reading(costs = false), "12.3") }
        assertEquals(
            "O custo final informado exige uma OS de intermediário",
            assertThrows<DomainError.Invalid> { released.finalCost(sees, "12.3") }.message,
        )
        assertNull(released.finalCost(sees, null))
    }

    /**
     * Dia na fábrica, A2-23 e A2-24: o custo apurado do intermediário é o material baixado nos apontamentos vivos pelo custo
     * gravado, a perda do encerramento e, por etapa, o que ela trabalhou (boas e perdidas) × os minutos por unidade × o
     * R$/hora. As contas do testador: OS-0002, 16 PL × R$ 41,20 + 0,0592 GL × R$ 117,10 + 40 min a R$ 38,55/h ≈ R$ 691,83;
     * OS-0003, 6 PL × R$ 69,50 + 0,03 GL × R$ 98,40 + 3,5 FL × R$ 1,20 (0,5 de perda no encerramento) + 9 min a R$ 32,00/h + 12
     * min a R$ 38,55/h ≈ R$ 436,66.
     */
    @Test fun theIntermediateCostIsTheMaterialTheLossAndTheMinutesOfTheRoute() {
        val (plate, paint, sandpaper) = Triple(id(), id(), id())
        fun step(name: String, minutes: String) =
            RouteStep(name, parameters = listOf(StepParameter(ParameterKind.TIME, "Tempo", minutes = minutes.toBigDecimal())))
        fun line(material: UUID, actual: String, cost: String) =
            ReportMaterial(material, q(actual), q(actual), UnitCost.of(cost.toBigDecimal()))
        fun work(step: Int, quantity: Int, lost: Int = 0, reversed: Boolean = false) =
            StageReport(id(), 0, step, quantity, emptyList(), null, now, lost = lost, reversed = reversed)
        val rates = mapOf("Lixamento" to Money.of("32".toBigDecimal()), "Pintura" to Money.of("38.55".toBigDecimal()))
        val second = intermediate.copy(quantity = 16, pieces = emptyList(), productSteps = listOf(step("Pintura", "2.5")))
        val (undone, six, ten) = Triple(work(0, 8, reversed = true), work(0, 6), work(0, 9, lost = 1))
        val painted = mapOf(
            undone.requestId to listOf(line(plate, "8", "41.20")),
            six.requestId to listOf(line(plate, "6", "41.20")),
            ten.requestId to listOf(line(plate, "10", "41.20"), line(paint, "0.0592", "117.10")),
        )
        assertEquals("691.83", ClosureCost.of(second.inWork(), listOf(undone, six, ten), painted, emptyList(), rates).toString())
        val third = intermediate.copy(
            quantity = 6,
            pieces = emptyList(),
            productSteps = listOf(step("Lixamento", "1.5"), step("Pintura", "2")),
        )
        val (sanded, varnished) = work(0, 6) to work(1, 6)
        val used = mapOf(
            sanded.requestId to listOf(line(plate, "6", "69.50"), line(sandpaper, "3", "1.20")),
            varnished.requestId to listOf(line(paint, "0.03", "98.40")),
        )
        val loss = listOf(line(sandpaper, "0.5", "1.20"))
        assertEquals("436.66", ClosureCost.of(third.inWork(), listOf(sanded, varnished), used, loss, rates).toString())
    }

    /**
     * Os ramos do custo apurado: a linha sem custo médio fica fora; o apontamento de etapa fora do roteiro, de peça que não existe
     * ou de etapa sem R$/hora não soma minutos; na peça, os minutos da etapa são do kit e se dividem pelas peças por kit (4 × 3
     * min × R$ 38,55/h ÷ 2 = R$ 3,855), mais 1 × R$ 10,00 de material: R$ 13,86.
     */
    @Test fun theClosureCostLeavesOutWhatHasNoPriceOrRoute() {
        val (plate, glue) = id() to id()
        fun step(name: String) = RouteStep(name, parameters = listOf(StepParameter(ParameterKind.TIME, "Tempo", minutes = BigDecimal(3))))
        val order = intermediate.copy(
            quantity = 4,
            pieces = listOf(OrderPiece("Placa", 2, listOf(step("Pintura"), step("Secagem")))),
            productSteps = emptyList(),
        )
        val reports = listOf(0 to 0, 0 to 1, 0 to 5, 9 to 0).map { (piece, step) ->
            StageReport(id(), piece, step, 4, emptyList(), null, now)
        }
        val rows = mapOf(
            reports.first().requestId to
                listOf(ReportMaterial(plate, q("1"), q("1"), UnitCost.of(BigDecimal.TEN)), ReportMaterial(glue, q("2"), q("2"), null)),
        )
        val rates = mapOf("Pintura" to Money.of("38.55".toBigDecimal()))
        val unpriced = listOf(ReportMaterial(glue, q("1"), q("1"), null))
        assertEquals("13.86", ClosureCost.of(order.inWork(), reports, rows, unpriced, rates).toString())
    }

    /**
     * Dia na fábrica, R2-04: o encerramento grava o que a tela mostrou. Sem perda, R$ 672,48 (672,4849 baixado); a perda de
     * 0,01 de Tinta acrílica branca a R$ 118,49 vale R$ 1,18, e o custo fica R$ 673,66, não os R$ 673,67 da soma sem arredondar.
     */
    @Test fun theClosureLossAddsInCentsAsTheScreenShowsIt() {
        val (plate, paint) = id() to id()
        val painted = StageReport(id(), 0, 0, 14, emptyList(), null, now)
        val rows = mapOf(painted.requestId to listOf(ReportMaterial(plate, q("1"), q("1"), UnitCost.of("672.4849".toBigDecimal()))))
        val loss = listOf(ReportMaterial(paint, q("0.01"), q("0.01"), UnitCost.of("118.49".toBigDecimal())))
        val order = intermediate.copy(quantity = 16, pieces = emptyList(), productSteps = emptyList())
        assertEquals("672.48", ClosureCost.of(order.inWork(), listOf(painted), rows, emptyList(), emptyMap()).toString())
        assertEquals("673.66", ClosureCost.of(order.inWork(), listOf(painted), rows, loss, emptyMap()).toString())
    }

    /**
     * Dia na fábrica, R1-07 (decisão de 11/12): o serviço reconhecido dos lotes de terceiro da OS entra inteiro no custo apurado.
     * Os R$ 672,48 do R2-04 com R$ 7,50 de pintura terceirizada (3 peças devolvidas a R$ 2,50) e R$ 2,00 de lixa (1 a R$ 2,00)
     * dão R$ 681,98.
     */
    @Test fun theRecognizedServiceOfThePartnersEntersTheClosureCost() {
        val painted = StageReport(id(), 0, 0, 14, emptyList(), null, now)
        val rows = mapOf(painted.requestId to listOf(ReportMaterial(id(), q("1"), q("1"), UnitCost.of("672.4849".toBigDecimal()))))
        val painting = PartnerStep(StepTarget.Piece(0, 1), 4, 3, 1, Money.of("7.50".toBigDecimal()))
        val sanding = PartnerStep(StepTarget.Piece(0, 2), 1, 1, 0, Money.of(BigDecimal(2)))
        val order = intermediate.copy(quantity = 16, pieces = emptyList(), productSteps = emptyList())
            .inWork(partner = listOf(painting, sanding))
        assertEquals("9.50", ClosureCost.service(order).toString())
        assertEquals("681.98", ClosureCost.of(order, listOf(painted), rows, emptyList(), emptyMap()).toString())
    }

    /**
     * Composição, 5.3 (decisão 2): a placa do corte conta pelo corte inteiro. Na OS de 100 Vilas Natalinas 2, o Chalé (100
     * peças, 33 por placa) pede 2 cortes = 4 placas e a Casinha (200 peças, 49 por placa) 3 cortes = 6: 10 placas, e não 7,11. A
     * parte que não é placa do corte (o item direto) segue a fração.
     */
    @Test fun theCuttingPlateCountsByWholeCut() {
        val (board, box, unit) = listOf(id(), id(), id())
        val cuts = listOf(PublishedCut(1, 33, 2), PublishedCut(2, 49, 2))
        fun needs(loose: String) = listOf(
            MaterialNeed(board, "Placa branca pintada", unit, "PL", q("0.071119"), q(loose), cuts),
            MaterialNeed(box, "Caixa", unit, "CX", q("1")),
        )
        fun required(kits: Int, loose: String = "0") = ProductionOrder.materials(needs(loose), kits).map { "${it.required}" }
        assertEquals(listOf("10", "100"), required(100))
        assertEquals("0.071119", ProductionOrder.materials(needs("0"), 100).first().perKit.toString())
        assertEquals(listOf("6", "66"), required(66))
        assertEquals(listOf("8", "67"), required(67))
        assertEquals(listOf("35", "100"), required(100, "0.25"))
        val fraction = ProductionOrder.materials(listOf(MaterialNeed(board, "Placa", unit, "PL", q("0.071119"))), 100)
        assertEquals(listOf("7.1119"), fraction.map { "${it.required}" })
    }

    /**
     * ADR 0022: na matéria-prima do produto intermediário o rendimento não tem ciclo. 1 GL rende 270 placas: 10 placas reservam 0,037037 GL,
     * e não o galão inteiro; 270, exatamente 1 GL, e não 270 × 0,003704.
     */
    @Test fun theYieldWithoutACycleReservesTheExactFraction() {
        val paint = MaterialNeed(id(), "Tinta", id(), "GL", q("0.003704"), q("0"), listOf(PublishedCut(1, 270)))
        val required = listOf(1, 10, 270, 271, 540).map { "${ProductionOrder.materials(listOf(paint), it).single().required}" }
        assertEquals(listOf("0.003704", "0.037037", "1", "1.003704", "2"), required)
    }

    /** Composição, 5.5a: a OS liberada com falta mostra o que faltou, até ser encerrada. */
    @Test fun theOrderReleasedWithShortageShowsIt() {
        val missing = listOf(MaterialShortage(id(), "Placa branca pintada", "PL", q("4")))
        assertEquals(missing, released.copy(shortages = missing).view().shortages)
        assertEquals(listOf<MaterialShortage>(), released.view().shortages)
        assertEquals(listOf<MaterialShortage>(), released.copy(shortages = missing, closedAt = now).view().shortages)
    }

    /**
     * Composição, 5.7: a OS liberada com falta espera os materiais que faltaram, e a falta que resta é o necessário menos o já
     * reservado; coberta, ela sai do aviso. Rascunho e OS encerrada não esperam.
     */
    @Test fun theShortageShrinksAsTheOrderReservesWhatArrives() {
        val (board, box, unit) = listOf(id(), id(), id())
        val materials = listOf(
            OrderMaterial(board, "Placa branca pintada", unit, "PL", q("0.1"), q("10")),
            OrderMaterial(box, "Caixa", unit, "CX", q("1"), q("100")),
        )
        val missing = listOf(MaterialShortage(board, "Placa branca pintada", "PL", q("4")), MaterialShortage(box, "Caixa", "CX", q("100")))
        val waiting = released.copy(materials = materials, shortages = missing)
        assertTrue(waiting.waits)
        assertEquals(
            listOf(WaitingReservation(waiting.id, board, unit, q("10")), WaitingReservation(waiting.id, box, unit, q("100"))),
            waiting.waiting(setOf(board, box, id())),
        )
        assertEquals(listOf(box), waiting.waiting(setOf(box)).map { it.materialId })
        assertEquals(listOf(q("1"), q("100")), waiting.view(mapOf(board to q("9"))).shortages.map { it.quantity })
        assertEquals(listOf("Caixa" to q("40")), waiting.remaining(mapOf(board to q("10"), box to q("60"))).map { it.name to it.quantity })
        assertEquals(listOf<MaterialShortage>(), waiting.view(mapOf(board to q("12"), box to q("100"))).shortages)
        assertEquals(missing, waiting.view().shortages)
        for (still in listOf(waiting.copy(releasedAt = null), waiting.copy(closedAt = now), released)) {
            assertFalse(still.waits)
            assertEquals(listOf<WaitingReservation>(), still.waiting(setOf(board, box)))
        }
    }

    /** Composição, 5.4: a prévia da falta antes de criar a OS aceita o mesmo lote que a criação, de 1 a 1.000.000. */
    @Test fun thePreviewTakesTheLotOfTheCreation() {
        assertEquals(listOf(1, 1_000_000), listOf(ProductionOrder.lot(1), ProductionOrder.lot(1_000_000)))
        for (wrong in listOf(0, 1_000_001)) {
            val refused = assertThrows<DomainError.Invalid> { ProductionOrder.lot(wrong) }
            assertEquals("Informe de 1 a 1000000 unidades na OS", refused.message)
        }
    }

    /** Auditoria de UI, item 90: 3 kits de 2 caixas e 1 base pedem 6 e 3 prontas; a falta é o que o disponível não cobre. */
    @Test fun theKitLotAsksForItsFinishedProducts() {
        val (crate, base) = listOf(id(), id())
        val lines = listOf(OrderBundleLine(crate, "CX", "Caixa montada", 2), OrderBundleLine(base, "BS", "Base simples", 1))
        val finished = mapOf(crate to KitBalance(opening = 5, produced = 0, sold = 0, reserved = 1))
        assertEquals(
            listOf(
                MaterialAvailability(crate, "Caixa montada", "", q("6"), q("4"), q("2")),
                MaterialAvailability(base, "Base simples", "", q("3"), Quantity.ZERO, q("3")),
            ),
            PartNeeds.products(lines, 3, finished),
        )
        assertEquals(q("0"), PartNeeds.products(lines.take(1), 2, finished).single().shortage)
    }

    /** Composição, 5.3: com 6 placas pintadas livres, a OS de 100 Vilas tem falta de 4 PL; o material sem saldo falta inteiro. */
    @Test fun theShortageIsWhatTheFreeBalanceDoesNotCover() {
        val (board, box, unit) = listOf(id(), id(), id())
        val materials = listOf(
            OrderMaterial(board, "Placa branca pintada", unit, "PL", q("0.071119"), q("10")),
            OrderMaterial(box, "Caixa", unit, "CX", q("1"), q("100")),
        )
        val rows = MaterialNeed.availability(materials, mapOf(board to q("6")))
        assertEquals(
            listOf(
                MaterialAvailability(board, "Placa branca pintada", "PL", q("10"), q("6"), q("4")),
                MaterialAvailability(box, "Caixa", "CX", q("100"), Quantity.ZERO, q("100")),
            ),
            rows,
        )
        assertEquals(
            listOf(MaterialShortage(board, "Placa branca pintada", "PL", q("4"))),
            MaterialNeed.shortage(materials, mapOf(board to q("6"), box to q("100"))),
        )
        assertEquals(listOf<MaterialShortage>(), MaterialNeed.shortage(materials, mapOf(board to q("12"), box to q("100"))))
        // Economia: o livre negativo não cobre nada, e a falta não passa do necessário.
        val negative = MaterialNeed.availability(materials, mapOf(board to q("-3"))).first()
        assertEquals(listOf(q("-3"), q("10")), listOf(negative.available, negative.shortage))
    }

    @Test fun materialsSumRepeatedLinesWithinLedgerPrecision() {
        val material = UUID.randomUUID()
        val unit = UUID.randomUUID()
        val needs = listOf(
            MaterialNeed(material, "MDF", unit, "PL", Quantity.of("0.25".toBigDecimal())),
            MaterialNeed(material, "MDF", unit, "PL", Quantity.of("0.5".toBigDecimal())),
        )
        val line = ProductionOrder.materials(needs, 4).single()
        assertEquals("0.75" to "3", line.perKit.toString() to line.required.toString())
        assertEquals("MDF" to "PL", line.name to line.unitCode)
        val tooPrecise = listOf(MaterialNeed(material, "MDF", unit, "PL", Quantity.of("0.0000001".toBigDecimal())))
        assertEquals(
            "A necessidade de MDF excede a precisão do estoque. Revise a ficha ou o lote.",
            conflict { ProductionOrder.materials(tooPrecise, 1) }.message,
        )
        val part = UUID.randomUUID()
        assertEquals(part, released.inWork(parts = listOf(part)).partOf(0))
        assertThrows<IllegalStateException> { released.inWork(parts = listOf(null)).partOf(0) }
    }

    /**
     * Volta ao 10/10, 3.2: só a última etapa conta, somada por peça entre as OS; a da OS antiga vem com o andamento dela.
     * O apontamento do roteiro do produto não é peça e fica de fora.
     */
    @Test fun completedPartsCountTheLastStepOfEachOrderByRegisteredPart() {
        val (wheel, roof) = id() to id()
        val routed = released.copy(
            id = id(),
            pieces = listOf(
                OrderPiece("Roda", 4, listOf(RouteStep("Corte"), RouteStep("Montagem")), wheel),
                OrderPiece("Teto", 1, listOf(RouteStep("Corte")), roof),
            ),
            productSteps = listOf(RouteStep("Embalagem")),
        )
        val legacy = released.copy(id = id(), pieces = listOf(OrderPiece("Roda", 4, listOf(RouteStep("Corte")))))
        assertFalse(routed.lacksPartIds())
        assertTrue(legacy.lacksPartIds())
        assertFalse(legacy.copy(output = output.copy(materialId = legacy.productId)).lacksPartIds())
        val progress = mapOf(
            routed.id to
                listOf(
                    StepTotal(routed.id, 0, 0, 40),
                    StepTotal(routed.id, 0, 1, 12),
                    StepTotal(routed.id, 1, 0, 3),
                    StepTotal(routed.id, 2, 0, 1),
                ),
            legacy.id to listOf(StepTotal(legacy.id, 0, 0, 5)),
        )
        val work = listOf(routed.inWork(), legacy.inWork(parts = listOf(wheel)), released.copy(id = id()).inWork())
        assertEquals(mapOf(wheel to 17L, roof to 3L), ProductionOrder.completedParts(work, progress))
    }

    @Test fun kitReceiptsStayWithinTheBatchAndLeaveRoomForPartners() {
        fun accepts(
            order: ProductionOrder = released,
            quantity: Int = 3,
            previous: Int? = null,
            partners: Long = 0,
            external: Boolean = false,
        ) = ReceiptPolicy.acceptsKits(
            order.inWork(),
            KitCheck(quantity),
            previous?.let { KitCheck(it) },
            remaining = 10,
            withPartners = { partners },
            external = external,
        )
        assertTrue(accepts())
        assertTrue(accepts(quantity = 10))
        assertTrue(accepts(quantity = 1))
        assertFalse(accepts(previous = 3))
        conflict { accepts(previous = 2) }
        conflict { accepts(quantity = 0) }
        conflict { accepts(quantity = 11) }
        conflict { accepts(order = draft) }
        conflict { accepts(order = intermediate) }
        conflict { accepts(quantity = 8, partners = 3) }
        assertTrue(accepts(quantity = 7, partners = 3))
        assertTrue(accepts(quantity = 8, partners = 3, external = true))
    }

    /** Auditoria N1: a conferência interna não passa do que a última etapa de cada peça concluiu. */
    @Test fun kitReceiptsStopAtWhatTheLastStepFinished() {
        val twoSteps = released.copy(
            pieces = listOf(
                OrderPiece("Casinha", 2, listOf(RouteStep("Corte"), RouteStep("Montagem"))),
                OrderPiece("Teto", 1, listOf(RouteStep("Corte"))),
            ),
        )
        fun report(piece: Int, step: Int, quantity: Int) = StageReport(UUID.randomUUID(), piece, step, quantity, emptyList(), null, now)
        assertEquals(0L, RoutingProgress.finished(twoSteps.inWork(), emptyList()))
        val cutOnly = listOf(report(0, 0, 20), report(1, 0, 10))
        assertEquals(0L, RoutingProgress.finished(twoSteps.inWork(), cutOnly))
        val assembled = cutOnly + report(0, 1, 7) + report(0, 1, 2)
        assertEquals(4L, RoutingProgress.finished(twoSteps.inWork(), assembled))
        assertEquals(3L, RoutingProgress.finished(twoSteps.inWork(), assembled.filterNot { it.pieceIndex == 1 } + report(1, 0, 3)))
        // A peça de duas por kit vem depois: o concluído dela também é dividido, e não só o da primeira peça.
        val roofFirst = released.copy(pieces = twoSteps.pieces.reversed())
        assertEquals(4L, RoutingProgress.finished(roofFirst.inWork(), listOf(report(0, 0, 10), report(1, 0, 20), report(1, 1, 9))))
        // Peça sem etapa ou sem quantidade por kit não limita; sem nenhuma etapa no roteiro, vale o lote inteiro.
        val loose = twoSteps.copy(
            pieces =
            twoSteps.pieces + OrderPiece("Adesivo", 1, emptyList()) + OrderPiece("Brinde", 0, listOf(RouteStep("Corte"))),
        )
        assertEquals(4L, RoutingProgress.finished(loose.inWork(), assembled))
        val noRouting = released.copy(pieces = listOf(OrderPiece("Adesivo", 1, emptyList())))
        assertEquals(noRouting.quantity.toLong(), RoutingProgress.finished(noRouting.inWork(), emptyList()))
        // Com roteiro do produto, vale o concluído na última etapa dele, que recebe os kits que as peças fecharam.
        val packed = twoSteps.copy(productSteps = listOf(RouteStep("Embalagem")))
        assertEquals(0L, RoutingProgress.finished(packed.inWork(), assembled))
        assertEquals(2L, RoutingProgress.finished(packed.inWork(), assembled + report(2, 0, 2)))
        fun accepts(quantity: Int, unchecked: Long, external: Boolean = false) = ReceiptPolicy.acceptsKits(
            released.inWork(),
            KitCheck(quantity),
            null,
            remaining = 10,
            withPartners = { 0 },
            external = external,
            unchecked = { unchecked },
        )
        assertTrue(accepts(4, unchecked = 4))
        // R2-02: a recusa diz quantos kits a última etapa ainda tem para conferir.
        val unfinished = "A conferência passa do que a última etapa do roteiro concluiu: ela"
        assertEquals("$unfinished tem 4 unidades para conferir", conflict { accepts(5, unchecked = 4) }.message)
        assertEquals("$unfinished tem 1 unidade para conferir", conflict { accepts(2, unchecked = 1) }.message)
        assertEquals("$unfinished não tem unidade para conferir", conflict { accepts(1, unchecked = 0) }.message)
        assertTrue(accepts(5, unchecked = 0, external = true))
        val checks = listOf(IntermediateCheck(UUID.randomUUID(), 2, 1))
        assertTrue(ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 1, 1, checks, finished = 5))
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 2, 1, checks, finished = 5) }
    }

    @Test fun intermediateChecksAddUpToTheBatch() {
        val request = UUID.randomUUID()
        val entries = listOf(IntermediateCheck(UUID.randomUUID(), 4, 1), IntermediateCheck(request, 2, 0))
        assertTrue(ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 3, 0, entries))
        assertTrue(ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 0, 3, entries))
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 3, 1, entries) }
        assertFalse(ReceiptPolicy.acceptsIntermediate(intermediate, request, 2, 0, entries))
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate, request, 2, 1, entries) }
        assertThrows<DomainError.Invalid> { ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 0, 0, entries) }
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate.copy(closedAt = now), UUID.randomUUID(), 1, 0, emptyList()) }
    }

    /** O excedente pronto do produto intermediário entra pela conferência: o limite passa a ser o lote mais ele, e o terminado o conta. */
    @Test fun readyIntermediateExcessIsCheckedBeyondTheBatch() {
        val batch = listOf(IntermediateCheck(UUID.randomUUID(), intermediate.quantity, 0))
        val finished = intermediate.quantity + 3L
        assertTrue(ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 2, 1, batch, finished, excess = 3))
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 4, 0, batch, finished + 1, excess = 3) }
        conflict { ReceiptPolicy.acceptsIntermediate(intermediate, UUID.randomUUID(), 1, 0, batch, finished) }
    }

    @Test fun aKitReceiptHasNoLossesAndAtLeastOneKit() {
        ReceiptPolicy.requireKitEntry(quantity = 1, lost = 0)
        assertEquals(
            "A perda depois do roteiro exige o roteiro do produto na ficha",
            assertThrows<DomainError.Invalid> { ReceiptPolicy.requireKitEntry(quantity = 1, lost = 1) }.message,
        )
        assertEquals(
            "Informe um número inteiro a partir de 1",
            assertThrows<DomainError.Invalid> { ReceiptPolicy.requireKitEntry(quantity = 0, lost = 0) }.message,
        )
    }

    /**
     * T2-12: "Por conferir" é o que a conferência interna aceita agora: o lote que falta sem os kits com terceiros, até o que o
     * roteiro terminou e ninguém conferiu; nunca negativo.
     */
    @Test fun theKitsToCheckAreWhatTheInternalCheckAccepts() {
        assertEquals(3L, ReceiptPolicy.checkable(remaining = 4, withPartners = 0, unchecked = 3))
        assertEquals(2L, ReceiptPolicy.checkable(remaining = 4, withPartners = 2, unchecked = 3))
        assertEquals(0L, ReceiptPolicy.checkable(remaining = 1, withPartners = 0, unchecked = -1))
    }

    @Test fun uncheckedKitsAreTheRoutingAndTheSeparationsLessWhatWasCheckedInternally() {
        // Separação cancelada conta só o que chegou a montar: 6 + (5 + 3) - (10 - 4) = 8.
        val separations = listOf(Separation(id(), 5, 2, cancelled = false), Separation(id(), 4, 3, cancelled = true))
        assertEquals(8L, ReceiptPolicy.unchecked(released.inWork(separations), received = 10, returned = 4, finished = 6))
        assertEquals(6L, ReceiptPolicy.unchecked(released.inWork(), received = 0, returned = 0, finished = 6))
    }

    /** A separação que tirou as prontas da própria OS não soma outro kit: as peças de 1 kit dão 1 a conferir, antes e depois dela. */
    @Test fun aSeparationOfTheOrdersOwnPartsCountsOnce() {
        val part = id()
        val piece = released.pieces[0].copy(partId = part, perKit = 4)
        val order = released.copy(quantity = 2, pieces = listOf(piece), stockParts = listOf(StockPart(id(), 0, 1, 4, null)))
        val separated = order.inWork(listOf(Separation(id(), 1, 0, cancelled = false, held = mapOf(part to 4))))
        val toCheck = listOf(order.inWork(), separated).map { ReceiptPolicy.unchecked(it, 0, 0, RoutingProgress.finished(it, emptyList())) }
        assertEquals(listOf(1L, 1L), toCheck)
        // O mesmo com as 4 que a OS concluiu; a caixa saiu com o corte delas, e a separação não a devolve nem a repete.
        val cut = order.copy(stockParts = emptyList())
        val reports = listOf(StageReport(id(), 0, piece.steps.lastIndex, 4, emptyList(), null, now))
        val works = listOf(cut.inWork(), cut.inWork(separated.separations))
        assertEquals(listOf(1L, 1L), works.map { ReceiptPolicy.unchecked(it, 0, 0, RoutingProgress.finished(it, reports)) })
        assertEquals(listOf(1L, 1L), works.map { RoutingProgress.boxed(it, reports) })
    }

    /**
     * A2-31 e R2-07 (dia na fábrica): com roteiro do produto, os kits separados entram na 1ª etapa dele e a conferência só aceita
     * os que a última etapa terminou; a separação só cabe no que falta ao lote e só se cancela enquanto a 1ª etapa não tomou os
     * kits dela, os que ela tomou depois de a separação existir. Sem roteiro do produto, a separação conta como kit montado.
     */
    @Test fun separatedKitsGoThroughTheProductRoute() {
        val routed = released.copy(quantity = 5, productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        fun report(piece: Int, step: Int, quantity: Int) = StageReport(id(), piece, step, quantity, emptyList(), null, now)
        val two = Separation(id(), 2, 0, cancelled = false)
        val separated = routed.inWork(listOf(two))
        val first = RoutingProgress.balances(separated, emptyList())[1][0]
        assertEquals(listOf(2L, 2L), listOf(first.available, first.fromStock))
        val took = RoutingProgress.balances(separated, listOf(report(1, 0, 1)))[1][0]
        assertEquals(listOf(1L, 1L), listOf(took.available, took.fromStock))
        // A separação leva as prontas que tirou da OS (A2-26, R2-07): elas não fecham kits de novo.
        val part = id()
        val given = routed.copy(pieces = listOf(routed.pieces[0].copy(partId = part)), stockParts = listOf(StockPart(id(), 0, 1, 4, null)))
        val moved = RoutingProgress.balances(given.inWork(listOf(two.copy(held = mapOf(part to 4)))), emptyList())[1][0]
        assertEquals(listOf(2L, 2L), listOf(moved.available, moved.fromStock))
        val free = RoutingProgress.balances(given.inWork(listOf(two)), emptyList())[1][0]
        assertEquals(listOf(4L, 2L), listOf(free.available, free.fromStock))
        assertEquals(0L, ReceiptPolicy.unchecked(separated, received = 0, returned = 0, finished = 0))
        assertEquals(2L, ReceiptPolicy.unchecked(released.inWork(listOf(two)), received = 0, returned = 0, finished = 0))
        // Os kits que a 1ª etapa tomou depois da separação são dela e levam as peças dela, não as da OS.
        assertEquals(0L, ReceiptPolicy.routed(received = 0, returned = 0, listOf(two), taken = 2, sent = 0))
        assertEquals(1L, ReceiptPolicy.routed(received = 0, returned = 0, listOf(two), taken = 3, sent = 0))
        val later = two.copy(assembledBefore = 2)
        assertEquals(2L, ReceiptPolicy.routed(received = 0, returned = 0, listOf(later), taken = 2, sent = 0))
        assertEquals(mapOf(later.id to 1L), SeparatedKits.used(listOf(later), taken = 3))
        // As casinhas cortadas já fecham 4 dos 5 kits (2 por kit): cabe separar só 1.
        val cut = listOf(report(0, 0, 8))
        assertEquals(0, SeparatedKits.requireSeparable(routed.inWork(), cut, 1, emptyMap()))
        val full = conflict { SeparatedKits.requireSeparable(routed.inWork(), cut, 2, emptyMap()) }
        assertEquals("A etapa Montagem só recebe mais 1 unidade nesta OS", full.message)
        assertEquals(0, SeparatedKits.requireSeparable(released.inWork(), cut, 2, emptyMap()))
        val whole = conflict { SeparatedKits.requireSeparable(routed.inWork(), cut + report(0, 0, 2), 1, emptyMap()) }
        assertEquals("A etapa Montagem já tem as unidades do lote inteiro desta OS", whole.message)
        // A separação grava os kits que a Montagem já tomou; a que tira as prontas da OS não ocupa vaga a mais no lote.
        assertEquals(1, SeparatedKits.requireSeparable(routed.inWork(), cut + report(1, 0, 1), 1, emptyMap()))
        SeparatedKits.requireSeparable(given.inWork(), emptyList(), 5, mapOf(part to 4))
        SeparatedKits.requireCancellable(separated, emptyList(), two.id)
        val assembled = listOf(report(1, 0, 2))
        val used = conflict { SeparatedKits.requireCancellable(separated, cut + assembled, two.id) }
        assertEquals("A etapa Montagem já usou unidades desta separação: estorne os apontamentos dela antes de cancelar", used.message)
        SeparatedKits.requireCancellable(routed.inWork(listOf(later)), cut + assembled, later.id)
        // O kit separado perdido na Montagem também foi tomado por ela (R2-03).
        conflict { SeparatedKits.requireCancellable(separated, listOf(StageReport(id(), 1, 0, 0, emptyList(), null, now, 1)), two.id) }
        // Só os kits separados que a 1ª etapa tomou e nenhuma conferência levou podem conferir a separação.
        assertEquals(0, SeparatedKits.checkable(separated, emptyList(), 2))
        assertEquals(1, SeparatedKits.checkable(separated, listOf(report(1, 0, 1)), 2))
        assertEquals(-1, SeparatedKits.checkable(separated, emptyList(), -1))
        assertEquals(2, SeparatedKits.checkable(released.inWork(listOf(two)), emptyList(), 2))
    }

    /**
     * R2-03, decisão de 11/12/2026 (opção (b)): a perda no roteiro do produto sai primeiro dos kits da própria OS que a 1ª etapa
     * tomou sem conferência e, depois, dos separados, que a separação dá por consumidos; o estorno da perda os devolve. O kit
     * separado perdido não conta como conferido da separação.
     */
    @Test fun aSeparatedKitLostInTheRouteIsConsumedByTheSeparation() {
        val routed = released.copy(quantity = 3, productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        fun montagem(done: Int, lost: Int = 0) = listOf(StageReport(id(), 1, 0, done, emptyList(), null, now, lost))
        val two = Separation(id(), 2, 0, cancelled = false)
        // A Montagem tomou os 2 kits separados e perdeu 1: a separação o dá por consumido, uma vez só.
        val separated = routed.inWork(listOf(two))
        assertEquals(mapOf(two.id to 1), SeparatedKits.lost(separated, montagem(1, lost = 1), received = 0))
        val consumed = routed.inWork(listOf(two.copy(consumed = 1, lost = 1)))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(consumed, montagem(1, lost = 1), received = 0))
        // O estorno da perda devolve o kit à separação.
        assertEquals(mapOf(two.id to 0), SeparatedKits.lost(consumed, montagem(2), received = 0))
        // A perda sai primeiro do kit da própria OS que a Montagem tomou sem conferência; conferido ele, ela é do separado.
        val later = routed.inWork(listOf(two.copy(assembledBefore = 1)))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(later, montagem(2, lost = 1), received = 0))
        assertEquals(mapOf(two.id to 1), SeparatedKits.lost(later, montagem(2, lost = 1), received = 1))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(released.inWork(listOf(two)), emptyList(), 0))
        // Dos 3 kits que as conferências e a perda levaram da separação de 6, 1 é o perdido: só 2 conferidos são dela.
        val six = Separation(id(), 6, 3, cancelled = false, lost = 1)
        assertEquals(1L, ReceiptPolicy.routed(received = 3, returned = 0, listOf(six), taken = 0, sent = 0))
    }

    /**
     * Terceiro dia, T2-17: a Montagem toma o kit separado e a Embalagem o perde; depois a OS monta outros 3 kits com as peças
     * dela. A perda continua da separação: os kits que a 1ª etapa toma depois de uma perda não a cobrem. A perda seguinte, com
     * kits da OS no roteiro, sai deles. Os apontamentos vêm do mais recente.
     */
    @Test fun theOrderKitsTakenAfterALossDoNotCoverIt() {
        val routed = released.copy(quantity = 5, productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        fun report(step: Int, done: Int, lost: Int = 0) = StageReport(id(), 1, step, done, emptyList(), null, now, lost)
        val one = Separation(id(), 1, 0, cancelled = false)
        val separated = routed.inWork(listOf(one))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(separated, emptyList(), received = 0))
        val lostInPacking = listOf(report(1, 0, lost = 1), report(0, 1))
        assertEquals(mapOf(one.id to 1), SeparatedKits.lost(separated, lostInPacking, received = 0))
        val consumed = routed.inWork(listOf(one.copy(consumed = 1, lost = 1)))
        val later = listOf(report(1, 3), report(0, 3)) + lostInPacking
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(consumed, later, received = 0))
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(consumed, later, received = 3))
        val again = listOf(report(1, 0, lost = 1), report(0, 3)) + lostInPacking
        assertEquals(emptyMap<UUID, Int>(), SeparatedKits.lost(consumed, again, received = 0))
    }

    /**
     * R2-07, decisão de 11/12/2026 (opção (b)): o encerramento é recusado enquanto a 1ª etapa do roteiro do produto tiver kits
     * separados que nenhuma conferência nem perda levou; a recusa diz quantos e o que fazer. Sem roteiro do produto, nada a
     * esperar.
     */
    @Test fun anUncheckedSeparatedKitInTheRouteHoldsTheClosure() {
        val routed = released.copy(quantity = 3, productSteps = listOf(RouteStep("Montagem"), RouteStep("Embalagem")))
        fun montagem(done: Int, lost: Int = 0) = listOf(StageReport(id(), 1, 0, done, emptyList(), null, now, lost))
        val two = Separation(id(), 2, 0, cancelled = false)
        val both = conflict { SeparatedKits.requireClosable(routed.inWork(listOf(two)), montagem(2)) }
        assertEquals("Há 2 unidades separadas desta OS no roteiro sem conferência: confira-as ou aponte a perda", both.message)
        val lost = routed.inWork(listOf(two.copy(consumed = 1, lost = 1)))
        val one = conflict { SeparatedKits.requireClosable(lost, montagem(1, lost = 1)) }
        assertEquals("Há 1 unidade separada desta OS no roteiro sem conferência: confira-a ou aponte a perda", one.message)
        SeparatedKits.requireClosable(routed.inWork(listOf(two.copy(consumed = 2, lost = 1))), montagem(1, lost = 1))
        SeparatedKits.requireClosable(routed.inWork(listOf(two)), emptyList())
        SeparatedKits.requireClosable(released.inWork(listOf(two)), emptyList())
    }

    @Test fun recountIsAppliedOrHeldByTheAvailableBalance() {
        val line = ReceiptRevision(UUID.randomUUID(), 10, 8, 2)
        val raised = KitRecount.open(line, 2, 9, "Achados", receivedTotal = 8, capacity = 10, available = 0)
        assertEquals(KitRecount(line.id, 2, 8, 9, "Achados", RecountState.APPLIED, null), raised)
        assertEquals(
            listOf<Any?>(2, 8, 9, "Achados", null),
            listOf(raised.revision, raised.prior, raised.counted, raised.reason, raised.resolution),
        )
        assertEquals(10, line.quantity)
        assertEquals(1, raised.delta)
        assertEquals(listOf(true, 0), listOf(raised.adds(), raised.removed()))
        val held = KitRecount.open(line, 2, 5, "Quebra", receivedTotal = 8, capacity = 10, available = 2)
        assertEquals(RecountState.PENDING, held.state)
        assertEquals(listOf(false, 3), listOf(held.adds(), held.removed()))
        assertEquals(RecountState.APPLIED, KitRecount.open(line, 2, 6, "Quebra", 8, 10, available = 2).state)
        // Com o disponível já negativo (ADR 0055), só a redução fica retida: a correção para mais entra.
        val short = listOf(10, 6).map { KitRecount.open(line, 2, it, "Contagem", 8, 10, available = -5).state }
        assertEquals(listOf(RecountState.APPLIED, RecountState.PENDING), short)
        // Varredura V05: cada recusa diz o motivo, e não só "confira".
        assertEquals(
            "Esta conferência já foi corrigida; consulte a revisão atual",
            conflict { KitRecount.open(line, 1, 9, "Achados", 8, 10, 0) }.message,
        )
        assertEquals(
            "A quantidade recontada é igual à vigente desta conferência",
            conflict { KitRecount.open(line, 2, 8, "Igual", 8, 10, 0) }.message,
        )
        assertEquals(
            "A correção passa do lote da OS: as conferências somariam 11 de no máximo 10 unidades",
            conflict { KitRecount.open(line, 2, 11, "Acima", 8, 10, 0) }.message,
        )
        assertEquals(2, KitRecount.open(line, 2, 10, "No limite", 8, 10, 0).delta)
        // Achado 13 do manual: como a conferência, a correção não soma mais do que a última etapa terminou; para menos, sempre cabe.
        raised.requireFinished(8, unchecked = 1)
        held.requireFinished(8, unchecked = -1)
        assertEquals(
            "A correção passa do que a última etapa do roteiro terminou: as conferências somariam 9 de no máximo 8 unidades. " +
                "Aponte antes a produção que falta",
            conflict { raised.requireFinished(8, unchecked = 0) }.message,
        )
        assertEquals(RecountState.PENDING, RecountState.parse("pending"))
        assertEquals("Estado da correção inválido", assertThrows<DomainError.Invalid> { RecountState.parse("open") }.message)

        held.requireSameRequest(line.id, 2, 5, "Quebra")
        conflict { held.requireSameRequest(UUID.randomUUID(), 2, 5, "Quebra") }
        conflict { held.requireSameRequest(line.id, 3, 5, "Quebra") }
        conflict { held.requireSameRequest(line.id, 2, 4, "Quebra") }
        conflict { held.requireSameRequest(line.id, 2, 5, "Outra") }

        assertTrue(held.resolves("Baixa", unreserved = 3))
        // A2-27: a divergência aberta diz quantos kits ainda faltam no saldo, e a recusa de conciliar também.
        assertEquals(listOf(4L, 1L, 0L, 0L), listOf(-1L, 2L, 3L, 9L).map { held.missing(it) })
        assertEquals(
            "Para conciliar, o saldo do produto precisa cobrir 3 unidades e cobre 2: falta 1 unidade",
            conflict { held.resolves("Baixa", unreserved = 2) }.message,
        )
        assertEquals(
            "Para conciliar, o saldo do produto precisa cobrir 3 unidades e cobre 0: faltam 3 unidades",
            conflict { held.resolves("Baixa", unreserved = 0) }.message,
        )
        val applied = held.copy(state = RecountState.APPLIED, resolution = "Baixa")
        assertEquals("Baixa", applied.resolution)
        assertEquals(listOf("pending", "applied", "replaced"), RecountState.entries.map { it.key })
        assertEquals("pending", RecountState.PENDING.toString())
        assertFalse(applied.resolves("Baixa", 0))
        assertEquals(0L, applied.missing(0))
        conflict { applied.resolves("Outra", 0) }
    }

    /** Terceiro dia, T2-11: a divergência que a recontagem refeita substituiu não espera mais nada no saldo nem se concilia. */
    @Test fun aReplacedRecountNeitherWaitsNorIsReconciled() {
        val replaced = KitRecount(UUID.randomUUID(), 0, 12, 0, "Engano", RecountState.REPLACED, "Eram 12")
        assertEquals(0L, replaced.missing(0))
        assertEquals(
            "A recontagem foi refeita, e esta divergência já está fechada",
            conflict { replaced.resolves("Baixa", 12) }.message,
        )
        val line = ReceiptRevision(UUID.randomUUID(), 12, 12, 0)
        val restored = listOf(0 to 12, 1 to 12, 0 to 10).map { (seen, counted) -> line.restoredBy(seen, counted) }
        assertEquals(listOf(true, false, false), restored)
    }

    @Test fun stageLossLeavesTheStepWithoutReachingTheNextOne() {
        val now = Instant.parse("2026-12-02T12:00:00Z")
        val order = ProductionOrder(
            id(), 2, id(), "VN1", "Vila", 1, 150, now, now,
            listOf(OrderPiece("Casinha Branca", 2, listOf(RouteStep("Corte Laser"), RouteStep("Limpeza")))), emptyList(),
        )
        val cut = StageReport(id(), 0, 0, 60, emptyList(), "Operador", now, lost = 4)
        val execution = RoutingProgress.of(order.inWork(), listOf(cut))
        val (laser, cleaning) = execution.pieces.single().steps
        assertEquals("236", laser.available.toString())
        assertEquals("4", laser.lost.toString())
        assertEquals("60", cleaning.available.toString())
        assertTrue(RoutingProgress.accepts(order.inWork(), execution, id(), StageCommand(0, 1, 0, emptyList(), lost = 60)))
        val over = assertThrows<DomainError.Conflict> {
            RoutingProgress.accepts(order.inWork(), execution, id(), StageCommand(0, 1, 50, emptyList(), lost = 11))
        }
        assertEquals("Peças concluídas e perdidas acima do saldo disponível nesta etapa (60)", over.message)
        for (bad in listOf(
            StageCommand(0, 1, 0, emptyList()),
            StageCommand(0, 1, -1, emptyList(), lost = 2),
            StageCommand(0, 1, 2, emptyList(), lost = -1),
        )) {
            assertThrows<DomainError.Invalid> { RoutingProgress.accepts(order.inWork(), execution, id(), bad) }
        }
        for (missing in listOf(StageCommand(1, 0, 1, emptyList()), StageCommand(0, 2, 1, emptyList()))) {
            assertThrows<DomainError> { RoutingProgress.accepts(order.inWork(), execution, id(), missing) }
        }
        assertThrows<DomainError.Conflict> {
            RoutingProgress.accepts(order.inWork(), execution, cut.requestId, StageCommand(0, 0, 60, emptyList(), lost = 0))
        }
    }

    /** Encerramento (Economia): a perda de cada material é uma linha, na ordem da OS; o material omitido não gera linha. */
    @Test fun closureLossesAreOneLinePerMaterialOfTheOrder() {
        val paint = OrderMaterial(id(), "Tinta", id(), "L", q("0.15"), q("1.5"))
        val glue = OrderMaterial(id(), "Cola", id(), "G", q("1"), q("10"))
        val order = released.copy(materials = listOf(paint, glue))
        val lines = ClosureMaterials.of(order, listOf(Consumption(glue.materialId, q("2")), Consumption(paint.materialId, q("0.5"))))
        assertEquals(
            listOf(ReportMaterial(paint.materialId, Quantity.ZERO, q("0.5")), ReportMaterial(glue.materialId, Quantity.ZERO, q("2"))),
            lines,
        )
        val paintOnly = ClosureMaterials.of(order, listOf(Consumption(paint.materialId, q("1"))))
        assertEquals(listOf(paint.materialId), paintOnly.map { it.materialId })
        assertEquals(emptyList<ReportMaterial>(), ClosureMaterials.of(order, emptyList()))
        val repeated = conflict { ClosureMaterials.of(order, List(2) { Consumption(paint.materialId, q("1")) }) }
        assertEquals("Material repetido no encerramento", repeated.message)
        val foreign = conflict { ClosureMaterials.of(order, listOf(Consumption(id(), q("1")))) }
        assertEquals("Material ausente na ficha da OS", foreign.message)
    }

    /** Auditoria de UI: a busca acha a OS pelo número como a pessoa o escreve; o que não é número só procura no produto. */
    @Test fun theOrderFilterReadsTheNumberAndRefusesAnUnknownStatus() {
        val numbers = listOf("OS-0007", "os 7", "OS0007", " 0007 ", "7").map { OrderFilter.of(null, it).number }
        assertEquals(List(numbers.size) { 7L }, numbers)
        for (text in listOf("Carrinho", "CAR-7", "7 rodas", "OS-", "9".repeat(30))) assertNull(OrderFilter.of(null, text).number, text)
        assertEquals(OrderFilter(null, null), OrderFilter.of(null, "  "))
        assertEquals(OrderStatus.entries, OrderStatus.entries.map { OrderFilter.of(it.key, null).status })
        val unknown = assertThrows<DomainError.Invalid> { OrderFilter.of("open", null) }
        assertEquals("Situação da OS inválida", unknown.message)
    }
}
