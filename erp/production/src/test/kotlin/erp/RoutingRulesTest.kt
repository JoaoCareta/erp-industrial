package erp

import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.production.api.OrderOutput
import erp.production.api.OrderPiece
import erp.production.api.StageCard
import erp.production.api.StageTotal
import erp.production.domain.Consumption
import erp.production.domain.Execution
import erp.production.domain.IntermediateCheck
import erp.production.domain.LotYield
import erp.production.domain.MaterialProgress
import erp.production.domain.MaterialUse
import erp.production.domain.PieceProgress
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageProgress
import erp.production.domain.StageReport
import erp.production.domain.stageLanes
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.kernel.StepTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/** Saldos do roteiro, validação do apontamento e colunas do Kanban, sem banco. */
@Tag("unit")
class RoutingRulesTest {
    private val now = Instant.parse("2026-12-02T12:00:00Z")
    private val mdf = OrderMaterial(UUID.randomUUID(), "MDF", UUID.randomUUID(), "pl", q("0.5"), q("5"))
    private val order = ProductionOrder(
        UUID.randomUUID(), 7, UUID.randomUUID(), "VN1", "Vila", 1, 10, now, now,
        listOf(
            OrderPiece("Casinha", 2, listOf(RouteStep("Corte"), RouteStep("Pintura"))),
            OrderPiece("Roda", 1, listOf(RouteStep("Corte"))),
        ),
        listOf(mdf),
    )

    private fun report(piece: Int, step: Int, quantity: Int, lost: Int = 0, used: String? = null) = StageReport(
        UUID.randomUUID(),
        piece,
        step,
        quantity,
        listOfNotNull(used?.let { Consumption(mdf.materialId, q(it)) }),
        "Ana",
        now,
        lost,
    )

    private val reports = listOf(report(0, 0, 12, 2, "1.5"), report(0, 1, 5), report(1, 0, 10, used = "0.5"))
    private val before = RoutingProgress.of(order.inWork(), reports)

    private fun conflict(block: () -> Unit) = assertThrows<DomainError.Conflict>(block)

    private fun accepts(command: StageCommand, request: UUID = UUID.randomUUID(), on: ProductionOrder = order) =
        RoutingProgress.accepts(on.inWork(), before, request, command)

    private fun pieces(count: Long) = Quantity.of(count.toBigDecimal())

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    @Test fun routeIsThePieceStepsOrTheProductStepsAfterTheLastPiece() {
        val packing = listOf(RouteStep("Embalagem"))
        assertEquals(order.pieces[1].steps, order.route(1))
        assertNull(order.route(order.pieces.size))
        assertEquals(packing, order.copy(productSteps = packing).route(order.pieces.size))
        assertNull(order.copy(productSteps = packing).route(order.pieces.size + 1))
        assertNull(order.route(-1))
        // O alvo do contrato nos índices dos apontamentos: o produto vem depois das peças, e o kit inteiro não é etapa.
        assertEquals(1 to 0, order.indexed(StepTarget.Piece(1, 0)))
        assertEquals(order.pieces.size to 1, order.indexed(StepTarget.Product(1)))
        assertNull(order.indexed(StepTarget.WholeKit))
    }

    @Test fun eachStepReceivesWhatThePreviousOneCompleted() {
        val expected = Execution(
            order.id, 7, "Vila", 10, 1,
            listOf(
                PieceProgress(
                    0,
                    "Casinha",
                    pieces(20),
                    listOf(
                        StageProgress(0, "Corte", q("6"), q("12"), lost = q("2")),
                        StageProgress(1, "Pintura", q("7"), q("5"), lost = q("0")),
                    ),
                ),
                PieceProgress(1, "Roda", pieces(10), listOf(StageProgress(0, "Corte", q("0"), q("10"), lost = q("0")))),
            ),
            listOf(MaterialProgress(mdf.materialId, "MDF", "pl", q("5"), q("2"), q("3"))),
            reports,
            productId = order.productId,
        )
        // A reserva restante é a que o Estoque ainda guarda para a OS; sem reserva no Estoque, não resta nada.
        assertEquals(expected, RoutingProgress.of(order.inWork(), reports, mapOf(mdf.materialId to q("3"))))
        assertEquals(Quantity.ZERO, before.materials.single().remaining)
        conflict { RoutingProgress.of(order.copy(releasedAt = null).inWork(), reports) }
    }

    @Test fun reportsStayWithinTheStepBalance() {
        assertTrue(accepts(StageCommand(0, 0, 0, emptyList(), lost = 1)))
        assertTrue(accepts(StageCommand(0, 0, 4, listOf(Consumption(mdf.materialId, q("1"))), lost = 2)))
        assertTrue(accepts(StageCommand(0, 1, 7, emptyList())))
        conflict { accepts(StageCommand(0, 0, 5, emptyList(), lost = 2)) }
        conflict { accepts(StageCommand(0, 1, 8, emptyList())) }
        conflict { accepts(StageCommand(1, 0, 1, emptyList())) }
        conflict { accepts(StageCommand(0, 0, 1, listOf(Consumption(UUID.randomUUID(), q("1"))))) }
        conflict { accepts(StageCommand(0, 0, 1, emptyList()), on = order.copy(closedAt = now)) }
        for (wrong in listOf(
            StageCommand(0, 0, 0, emptyList()),
            StageCommand(0, 0, -1, emptyList(), 2),
            StageCommand(0, 0, 2, emptyList(), -1),
        )) {
            assertThrows<DomainError.Invalid> { accepts(wrong) }
        }
        for (missing in listOf(
            StageCommand(0, 2, 1, emptyList()),
            StageCommand(2, 0, 1, emptyList()),
            StageCommand(-1, 0, 1, emptyList()),
        )) {
            assertThrows<DomainError> { accepts(missing) }
        }
    }

    @Test fun aRepeatedKeyIsAcceptedOnlyWithTheSameData() {
        val recorded = reports.first()
        val same = StageCommand(0, 0, 12, recorded.consumption, lost = 2)
        assertFalse(accepts(same, recorded.requestId))
        assertFalse(accepts(same, recorded.requestId, order.copy(closedAt = now)))
        conflict { accepts(same.copy(quantity = 11), recorded.requestId) }
        // Foco 3: o tempo não entra na comparação. Depois que o apontamento consumiu o início, a repetição chega sem tempo (ou
        // com outro) e devolve o gravado, sem pedir o tempo de novo.
        assertFalse(accepts(same.copy(typedMinutes = 90), recorded.requestId))
    }

    @Test fun kanbanColumnsFollowTheRouteAndCollectFinishedPieces() {
        fun card(piece: Int, name: String, step: Int?, quantity: String) = StageCard(order.id, 7, piece, name, step, q(quantity))
        val columns = RoutingProgress.columns(listOf(before))
        assertEquals(
            listOf(
                StageTotal("Corte", listOf(card(0, "Casinha", 0, "6"))),
                StageTotal("Pintura", listOf(card(0, "Casinha", 1, "7"))),
                StageTotal(null, listOf(card(0, "Casinha", null, "5"), card(1, "Roda", null, "10"))),
            ),
            columns,
        )
        assertEquals("15" to 2, columns.last().quantity.toString() to columns.last().cardCount)
        assertEquals(emptyList<StageTotal>(), RoutingProgress.columns(emptyList()))
        // Uma peça sem etapas visíveis não gera cartão de concluídas.
        val hidden = before.pieces.first().copy(pieceIndex = 2, steps = emptyList())
        assertEquals(columns, RoutingProgress.columns(listOf(before.copy(pieces = before.pieces + hidden))))
    }

    /** Varredura V03: liberada com falta, a reserva inicial é o que a reserva cobre, e a falta que resta aparece no material. */
    @Test fun aShortOrderShowsWhatWasReservedAndWhatIsMissing() {
        val short = order.copy(shortages = listOf(MaterialShortage(mdf.materialId, "MDF", "pl", q("4"))))
        fun shown(on: ProductionOrder, left: String?, covered: String): List<String?> {
            val reserved = left?.let { mapOf(mdf.materialId to q(it)) }.orEmpty()
            val material = RoutingProgress.of(on.inWork(), emptyList(), reserved, mapOf(mdf.materialId to q(covered))).materials.single()
            return listOf(material.initial, material.remaining, material.shortage).map { it?.toString() }
        }
        assertEquals(listOf("1", "1", "4"), shown(short, "1", "1"))
        // Sem falta na liberação, a reserva inicial é o que o Estoque reservou e não há falta: o necessário, ou menos quando as
        // peças do estoque pouparam parte dele (achado 12 do manual).
        assertEquals(listOf("5", "5", null), shown(order, "5", "5"))
        assertEquals(listOf("1", "1", null), shown(order, "1", "1"))
        // O material sem linha de reserva (as peças o pouparam inteiro, sem inventário dele) não teve reserva nenhuma.
        assertEquals("0", RoutingProgress.of(order.inWork(), emptyList(), covered = emptyMap()).materials.single().initial.toString())
        // Encerrada, a reserva inicial continua a que a reserva cobriu, e não há falta a esperar.
        assertEquals(listOf("1", "0", null), shown(short.copy(closedAt = now), null, "1"))
    }

    /**
     * Varredura V14: com roteiros diferentes, as colunas do Painel e as raias da prévia seguem a ordem dos roteiros, e não a
     * da primeira OS lida; roteiros que se contradizem seguem a ordem de leitura.
     */
    @Test fun columnsFollowTheRoutesAndNotTheFirstOrderRead() {
        fun work(vararg steps: String): Execution {
            val piece = OrderPiece("Casinha", 1, steps.map(::RouteStep))
            return RoutingProgress.of(order.copy(id = UUID.randomUUID(), pieces = listOf(piece)).inWork(), emptyList())
        }
        fun columns(vararg board: Execution) = RoutingProgress.columns(board.toList()).map { it.stage }
        val laser = work("Corte Laser", "Pintura")
        val full = work("Corte", "Pintura", "Montagem")
        assertEquals(listOf("Corte Laser", "Corte", "Pintura", "Montagem", null), columns(laser, full))
        val lanes = listOf(laser, full).stageLanes().map { it.first().third.name }
        assertEquals(listOf("Corte Laser", "Corte", "Pintura", "Montagem"), lanes)
        assertEquals(listOf("Corte", "Pintura", "Montagem", null), columns(full, work("Pintura", "Corte")))
    }

    private val cloth = StepParameter(ParameterKind.INFO, "Pano", text = "seco")

    /** Peça A (2 por kit) e B (1 por kit) pintadas em setores diferentes; o kit passa por Limpeza e Embalagem. */
    private val kit = order.copy(
        pieces = listOf(
            OrderPiece("A", 2, listOf(RouteStep("Pintura", "s1"))),
            OrderPiece("B", 1, listOf(RouteStep("Pintura", "s2"))),
        ),
        productSteps = listOf(RouteStep("Limpeza", "s3", listOf(cloth)), RouteStep("Embalagem")),
    )
    private val painted = listOf(report(0, 0, 8), report(1, 0, 5))

    private fun card(
        piece: Int,
        name: String,
        step: Int?,
        quantity: String,
        product: Boolean = false,
        on: ProductionOrder = kit,
        sector: String? = null,
    ) = StageCard(on.id, 7, piece, name, step, q(quantity), product, sector)

    @Test fun productRouteReceivesTheKitsThePiecesCompleted() {
        val work = RoutingProgress.of(kit.inWork(), painted)
        assertEquals(listOf(false, false, true), work.pieces.map { it.product })
        assertEquals(StageProgress(0, "Pintura", q("12"), q("8"), lost = q("0"), sectorId = "s1"), work.pieces[0].steps.single())
        assertEquals(
            PieceProgress(
                2,
                "Vila",
                pieces(10),
                listOf(
                    StageProgress(0, "Limpeza", q("4"), q("0"), lost = q("0"), sectorId = "s3", parameters = listOf(cloth)),
                    StageProgress(1, "Embalagem", q("0"), q("0"), lost = q("0")),
                ),
                product = true,
            ),
            work.pieces.last(),
        )
        // Peças sem etapa: o roteiro do produto recebe o lote inteiro.
        val loose = kit.copy(pieces = listOf(OrderPiece("A", 2, emptyList())))
        assertEquals(q("10"), RoutingProgress.of(loose.inWork(), emptyList()).pieces.last().steps.first().available)
    }

    @Test fun finishedFollowsTheLastProductStepWithLosses() {
        assertEquals(0L, RoutingProgress.finished(kit.inWork(), painted))
        assertEquals(0L, RoutingProgress.finished(kit.inWork(), painted + report(2, 0, 4)))
        assertEquals(3L, RoutingProgress.finished(kit.inWork(), painted + report(2, 0, 4) + report(2, 1, 3, lost = 1)))
        assertEquals(4L, RoutingProgress.finished(kit.copy(productSteps = emptyList()).inWork(), painted))
    }

    /**
     * Dia na fábrica, A2-20: o que o roteiro ainda entrega é o lote menos o que se perdeu nele. A peça perdida tira o kit que
     * ela faria (vale a peça mais atrasada), o kit perdido no roteiro do produto conta uma vez, e o estornado não conta.
     */
    @Test fun theLotLostInTheRouteIsNoLongerAttainable() {
        assertEquals(10L, LotYield.attainable(kit.inWork(), painted))
        val lostPieces = listOf(report(0, 0, 5, lost = 3), report(1, 0, 5))
        assertEquals(8L, LotYield.attainable(kit.inWork(), lostPieces))
        val lostKits = lostPieces + report(2, 0, 4, lost = 1) + report(2, 1, 2, lost = 1)
        assertEquals(6L, LotYield.attainable(kit.inWork(), lostKits))
        assertEquals(8L, LotYield.attainable(kit.inWork(), lostPieces + report(2, 0, 4, lost = 1).copy(reversed = true)))
        val single = order.copy(quantity = 16, pieces = listOf(OrderPiece("Placa pintada", 1, listOf(RouteStep("Pintura")))))
        assertEquals(15L, LotYield.attainable(single.inWork(), listOf(report(0, 0, 15, lost = 1))))
    }

    @Test fun acceptsProductStepReportsWithinBalance() {
        val work = RoutingProgress.of(kit.inWork(), painted)
        assertTrue(RoutingProgress.accepts(kit.inWork(), work, UUID.randomUUID(), StageCommand(2, 0, 3, emptyList(), lost = 1)))
        assertEquals(
            "Peças concluídas e perdidas acima do saldo disponível nesta etapa (4)",
            conflict { RoutingProgress.accepts(kit.inWork(), work, UUID.randomUUID(), StageCommand(2, 0, 5, emptyList())) }.message,
        )
        conflict { RoutingProgress.accepts(kit.inWork(), work, UUID.randomUUID(), StageCommand(2, 1, 1, emptyList())) }
        assertThrows<DomainError> { RoutingProgress.accepts(kit.inWork(), work, UUID.randomUUID(), StageCommand(2, 2, 1, emptyList())) }
        assertThrows<DomainError> { RoutingProgress.accepts(kit.inWork(), work, UUID.randomUUID(), StageCommand(3, 0, 1, emptyList())) }
    }

    @Test fun productColumnsComeAfterPiecesEvenWithTheSameName() {
        val paintedKit = order.copy(
            pieces = listOf(OrderPiece("A", 1, listOf(RouteStep("Pintura")))),
            productSteps = listOf(RouteStep("Pintura")),
        )
        val plain = order.copy(id = UUID.randomUUID(), pieces = listOf(OrderPiece("Roda", 1, listOf(RouteStep("Montagem")))))
        val painting = RoutingProgress.of(paintedKit.inWork(), listOf(report(0, 0, 6)))
        val board = listOf(painting, RoutingProgress.of(plain.inWork(), emptyList()))
        assertEquals(
            listOf(
                StageTotal("Pintura", listOf(card(0, "A", 0, "4", on = paintedKit))),
                StageTotal("Montagem", listOf(card(0, "Roda", 0, "10", on = plain))),
                StageTotal("Pintura", listOf(card(1, "Vila", 0, "6", product = true, on = paintedKit)), product = true),
                StageTotal(null, emptyList()),
            ),
            RoutingProgress.columns(board),
        )
    }

    @Test fun finalColumnHoldsOnlyFinishedKitsWhenThereIsAProductRoute() {
        val work = RoutingProgress.of(kit.inWork(), painted + report(2, 0, 4) + report(2, 1, 3))
        assertEquals(
            listOf(
                StageTotal("Pintura", listOf(card(0, "A", 0, "12", sector = "s1"), card(1, "B", 0, "5", sector = "s2"))),
                StageTotal("Limpeza", emptyList(), product = true),
                StageTotal("Embalagem", listOf(card(2, "Vila", 1, "1", product = true)), product = true),
                StageTotal(null, listOf(card(2, "Vila", null, "3", product = true))),
            ),
            RoutingProgress.columns(listOf(work)),
        )
    }

    @Test fun sameStepWithDifferentSectorsSharesOneColumn() {
        val columns = RoutingProgress.columns(listOf(RoutingProgress.of(kit.copy(productSteps = emptyList()).inWork(), painted)))
        val cards = listOf(card(0, "A", 0, "12", sector = "s1"), card(1, "B", 0, "5", sector = "s2"))
        assertEquals(StageTotal("Pintura", cards), columns.first())
        assertEquals(listOf("Pintura", null), columns.map { it.stage })
    }

    private fun reverses(report: StageReport, on: List<StageReport> = reports, delivered: Long = 0, key: UUID = UUID.randomUUID()) =
        RoutingProgress.acceptsReversal(order.inWork(), on, emptyMap(), key, report.requestId) { finished -> finished - delivered }

    private fun reversing(report: StageReport) = reports.map { if (it == report) it.copy(reversed = true) else it }

    private fun refusal(block: () -> Unit) = conflict(block).message

    @Test fun reversalGivesThePiecesBackToTheStage() {
        val painting = reports[1]
        assertTrue(reverses(painting))
        val after = RoutingProgress.of(order.inWork(), reversing(painting))
        val step = after.pieces[0].steps[1]
        assertEquals(listOf(q("12"), q("0")), listOf(step.available, step.completed))
        assertEquals(listOf(false, true, false), after.reports.map { it.reversed })
        assertEquals(2L, RoutingProgress.finished(order.inWork(), reports))
        assertEquals(0L, RoutingProgress.finished(order.inWork(), reversing(painting)))
    }

    @Test fun reversalReturnsTheConsumptionAndThePlannedUse() {
        // A Pintura, mais nova, terminou os kits que as Rodas completam: sai antes (a caixa é dela).
        val wheels = reports[2]
        val painted = reversing(reports[1])
        assertTrue(reverses(wheels, on = painted))
        val after = painted.map { if (it == wheels) it.copy(reversed = true) else it }
        val material = RoutingProgress.of(order.inWork(), after).materials.single()
        assertEquals(q("1.5"), material.consumed)
        val again = StageCommand(1, 0, 10, emptyList())
        assertTrue(RoutingProgress.accepts(order.inWork(), RoutingProgress.of(order.inWork(), after), UUID.randomUUID(), again))
        assertEquals(
            MaterialUse.planned(order.inWork(), painted - wheels, again),
            MaterialUse.planned(order.inWork(), after, again),
        )
    }

    @Test fun reversalOfThePartnerOfFinishedKitsWaitsForTheNewerLastStep() {
        assertEquals("Estorne antes o apontamento mais recente que terminou unidades", refusal { reverses(reports[2]) })
    }

    /** Terceiro dia, Q2-04: no roteiro do produto, quem seguiu são kits, e a recusa os chama pelo nome. */
    @Test fun reversalOfTheProductRouteSpeaksOfKits() {
        val cleaning = report(2, 0, 4)
        val newestFirst = listOf(report(2, 1, 3), cleaning) + painted.reversed()
        val message = refusal {
            RoutingProgress.acceptsReversal(kit.inWork(), newestFirst, emptyMap(), UUID.randomUUID(), cleaning.requestId) { it }
        }
        assertEquals("As unidades deste apontamento já seguiram no roteiro", message)
    }

    @Test fun reversalIsRefusedWhenTheNextStageUsedThePieces() {
        assertEquals("As peças deste apontamento já seguiram no roteiro", refusal { reverses(reports[0]) })
    }

    @Test fun reversalIsRefusedWhenKitsWereAlreadyReceived() {
        assertEquals("As peças deste apontamento já seguiram no roteiro", refusal { reverses(reports[2], delivered = 1) })
        assertTrue(reverses(reports[1], delivered = 0))
        assertEquals("As peças deste apontamento já seguiram no roteiro", refusal { reverses(reports[1], delivered = 1) })
    }

    /**
     * Só conta o que a conferência da própria OS tirou do roteiro: os kits que voltaram de terceiros (e os montados pela
     * separação) não passaram por ele, então não prendem o estorno.
     */
    @Test fun reversalCountsOnlyWhatTheOrderOwnConferenceTookFromTheRoute() {
        val painting = reports[1]
        val returned = { finished: Long -> ReceiptPolicy.unchecked(order.inWork(), 2, 2, finished) }
        assertTrue(RoutingProgress.acceptsReversal(order.inWork(), reports, emptyMap(), UUID.randomUUID(), painting.requestId, returned))
        val checked = { finished: Long -> ReceiptPolicy.unchecked(order.inWork(), 2, 0, finished) }
        assertEquals(
            "As peças deste apontamento já seguiram no roteiro",
            refusal {
                RoutingProgress.acceptsReversal(order.inWork(), reports, emptyMap(), UUID.randomUUID(), painting.requestId, checked)
            },
        )
    }

    /** O estorno da última etapa da peça tira das concluídas o que ele pôs no estoque de peças; as outras etapas, nada. */
    @Test fun aReversedLastStepGivesBackItsCompletedParts() {
        val (house, wheel) = UUID.randomUUID() to UUID.randomUUID()
        val registered = order.copy(pieces = order.pieces.zip(listOf(house, wheel)) { piece, part -> piece.copy(partId = part) })
        assertEquals(mapOf(house to 5L), registered.inWork().completedBy(reports[1]))
        assertEquals(emptyMap<UUID, Long>(), registered.inWork().completedBy(reports[0]))
        assertEquals(emptyMap<UUID, Long>(), registered.inWork().completedBy(report(0, 1, 0, lost = 2)))
        assertEquals(mapOf(wheel to 10L), order.inWork(parts = listOf(house, wheel)).completedBy(reports[2]))
        val intermediate = registered.copy(output = OrderOutput(UUID.randomUUID(), "INT", "Intermediário", UUID.randomUUID(), "un"))
        assertEquals(emptyMap<UUID, Long>(), intermediate.inWork().completedBy(reports[1]))
        val packing = registered.copy(productSteps = listOf(RouteStep("Embalagem")))
        assertEquals(emptyMap<UUID, Long>(), packing.inWork().completedBy(report(2, 0, 2)))
    }

    /** No intermediário, a conferência tira do roteiro as aprovadas e as perdidas. */
    @Test fun anIntermediateConferenceTakesApprovedAndLostFromTheRoute() {
        val entries = listOf(IntermediateCheck(UUID.randomUUID(), 3, 1), IntermediateCheck(UUID.randomUUID(), 2, 0))
        assertEquals(1L, ReceiptPolicy.unchecked(entries, 7))
        assertEquals(-1L, ReceiptPolicy.unchecked(entries, 5))
    }

    @Test fun reversalIsRefusedOnAClosedOrder() {
        val closed = order.copy(closedAt = now)
        val key = UUID.randomUUID()
        val message = refusal {
            RoutingProgress.acceptsReversal(closed.inWork(), reports, emptyMap(), key, reports[1].requestId, Long::unaryPlus)
        }
        assertEquals("OS encerrada", message)
    }

    @Test fun reversalIsRefusedTwiceAndItsKeyOnlyRepeatsTheSameReport() {
        val painting = reports[1]
        val key = UUID.randomUUID()
        val reversed = reversing(painting)
        val done = mapOf(key to painting.requestId)
        assertFalse(RoutingProgress.acceptsReversal(order.inWork(), reversed, done, key, painting.requestId) { it })
        assertFalse(RoutingProgress.acceptsReversal(order.copy(closedAt = now).inWork(), reversed, done, key, painting.requestId) { it })
        assertEquals(
            "Apontamento já estornado",
            refusal { RoutingProgress.acceptsReversal(order.inWork(), reversed, done, UUID.randomUUID(), painting.requestId) { it } },
        )
        assertEquals(
            "Chave de estorno reutilizada com outros dados",
            refusal { RoutingProgress.acceptsReversal(order.inWork(), reversed, done, key, reports[2].requestId) { it } },
        )
    }

    @Test fun reversalOfAMissingReportOrOfAReversalIsNotFound() {
        val key = UUID.randomUUID()
        val done = mapOf(key to reports[1].requestId)
        for (missing in listOf(UUID.randomUUID(), key)) {
            val error = assertThrows<DomainError.NotFound> {
                RoutingProgress.acceptsReversal(order.inWork(), reversing(reports[1]), done, UUID.randomUUID(), missing) { it }
            }
            assertEquals("Apontamento ausente nesta OS", error.message)
        }
    }

    @Test fun reversalOfAReportWithoutMaterialWorks() {
        val painting = reports[1]
        assertTrue(painting.consumption.isEmpty())
        assertTrue(reverses(painting))
        val material = RoutingProgress.of(order.inWork(), reversing(painting)).materials.single()
        assertEquals(q("2"), material.consumed)
    }
}
