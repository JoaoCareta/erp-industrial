package erp

import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PartnerStep
import erp.production.api.PieceInput
import erp.production.domain.Consumption
import erp.production.domain.MaterialUse
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.production.domain.StockParts
import erp.shared.kernel.DomainError
import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepTarget
import erp.stock.api.production.StockPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * Composição, 7.2: a baixa automática no apontamento, com a OS de 100 Vilas Natalinas 2 do plano. O Chalé leva a placa pintada
 * no corte (33 por placa, 2 placas por corte) e 0,5 g de cola na montagem; a Casinha, a placa no corte (49 por placa); a caixa é
 * item direto.
 */
@Tag("unit")
class MaterialUseTest {
    private val now = Instant.parse("2026-12-08T12:00:00Z")
    private val painted = OrderMaterial(UUID.randomUUID(), "Placa branca pintada", UUID.randomUUID(), "PL", q("0.071119"), q("10"))
    private val glue = OrderMaterial(UUID.randomUUID(), "Cola", UUID.randomUUID(), "G", q("0.5"), q("50"))
    private val carton = OrderMaterial(UUID.randomUUID(), "Caixa", UUID.randomUUID(), "CX", q("1"), q("100"))
    private val chalet = OrderPiece(
        "Chalé A Branca",
        1,
        listOf(RouteStep("Corte Laser"), RouteStep("Montagem")),
        inputs = listOf(
            PieceInput(painted.materialId, "Corte Laser", piecesPerPlate = 33, platesPerCut = 2),
            PieceInput(glue.materialId, "Montagem", q("0.5")),
        ),
    )
    private val house = OrderPiece(
        "Casinha Branca",
        2,
        listOf(RouteStep("Corte Laser")),
        inputs = listOf(PieceInput(painted.materialId, "Corte Laser", piecesPerPlate = 49, platesPerCut = 2)),
    )
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "VN2", "Vila Natalina 2", 1, 100, now, now, listOf(chalet, house),
        listOf(carton, painted, glue),
    )

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    /** Apontamento gravado com o consumo real [used] de cada material. */
    private fun report(piece: Int, step: Int, done: Int, lost: Int = 0, vararg used: Consumption) =
        StageReport(UUID.randomUUID(), piece, step, done, used.toList(), "Ana", now, lost)

    /** O apontamento como o servidor o grava sobre os [earlier]: o previsto do momento e o consumo real. */
    private fun recorded(work: OrderInWork, earlier: List<StageReport>, command: StageCommand): StageReport {
        val materials = ReportMaterials.of(work, earlier, command)
        return report(command.pieceIndex, command.stepIndex, command.quantity).copy(
            consumption = materials.map { Consumption(it.materialId, it.actual) },
            planned = materials.map { Consumption(it.materialId, it.planned) },
        )
    }

    private fun lines(order: ProductionOrder, reports: List<StageReport>, command: StageCommand) =
        ReportMaterials.debit(order, ReportMaterials.of(order.inWork(), reports, command))

    private fun debit(command: StageCommand, reports: List<StageReport> = emptyList()) =
        lines(order, reports, command).map { it.materialId to it.quantity.toString() }

    /** O apontamento com o ajuste com sinal [used] da versão anterior sobre o previsto. */
    private fun command(piece: Int, step: Int, done: Int, lost: Int = 0, used: Consumption? = null) =
        StageCommand(piece, step, done, lost = lost, adjustment = used)

    /**
     * A placa sai por corte inteiro, à medida que os cortes são apontados: 30 Chalés abrem 1 corte (2 PL); com 70 apontados,
     * o 2º corte (mais 2 PL); com os 100, nenhum corte novo. As 4 PL são as que a OS reservou para o Chalé.
     */
    @Test fun theCuttingPlateLeavesByWholeCutAsTheCutsAreReported() {
        val first = report(0, 0, 30)
        assertEquals(listOf(painted.materialId to "2"), debit(command(0, 0, 30)))
        assertEquals(listOf(painted.materialId to "2"), debit(command(0, 0, 38, lost = 2), listOf(first)))
        val second = report(0, 0, 38, lost = 2)
        assertEquals(emptyList<Pair<UUID, String>>(), debit(command(0, 0, 30), listOf(first, second)))
        assertEquals(listOf(painted.materialId to "6"), debit(command(1, 0, 200)))
    }

    /**
     * O rendimento sem ciclo (a tinta do produto intermediário: 1 GL rende 270 placas) sai na fração exata, pelas placas já apontadas: três
     * apontamentos de 90 fecham em 1 GL, o que a OS reservou, e a perda conta como a feita.
     */
    @Test fun theYieldWithoutACycleLeavesByTheExactFraction() {
        val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "GL", q("0.003704"), q("1"))
        val plate = OrderPiece(
            "Placa pintada",
            1,
            listOf(RouteStep("Pintura")),
            inputs = listOf(PieceInput(paint.materialId, "Pintura", piecesPerPlate = 270)),
        )
        val painting = order.copy(quantity = 270, pieces = listOf(plate), materials = listOf(paint))
        val (first, second) = listOf(report(0, 0, 90), report(0, 0, 80, lost = 10))
        fun leaves(reports: List<StageReport>) = lines(painting, reports, command(0, 0, 90)).map { it.quantity.toString() }
        assertEquals(listOf("0.333333"), leaves(emptyList()))
        assertEquals(listOf("0.333334"), leaves(listOf(first)))
        assertEquals(listOf("0.333333"), leaves(listOf(first, second)))
        assertEquals(listOf("0.037037"), lines(painting, emptyList(), command(0, 0, 10)).map { it.quantity.toString() })
    }

    /** A cola sai na montagem, 0,5 g por peça feita ou perdida; o corte do Chalé não baixa cola nem caixa; 9 kits, 9 caixas. */
    @Test fun eachInputLeavesOnlyAtItsStepForTheDoneAndLostPieces() {
        assertEquals(listOf(glue.materialId to "5.5"), debit(command(0, 1, 10, lost = 1)))
        assertEquals(listOf(painted.materialId), debit(command(0, 0, 1)).map { it.first })
        val reports = listOf(report(0, 0, 70), report(0, 0, 30), report(0, 1, 9, lost = 1), report(1, 0, 50))
        val totals = order.inWork().automaticUse(reports)
        assertEquals(
            mapOf(painted.materialId to "6", glue.materialId to "5", carton.materialId to "9"),
            totals.mapValues {
                it.value.stripTrailingZeros().toPlainString()
            },
        )
    }

    /**
     * O ajuste do operador soma ao automático: a perda sai a mais; a sobra sai a menos, até zerar o automático do material no
     * apontamento, e o material que zera não sai. A perda de um item direto sai sozinha; a sobra dele, sem automático, é recusada.
     */
    @Test fun theAdjustmentAddsALossOrSubtractsALeftoverUpToTheAutomaticUse() {
        val tenGlued = { used: String, material: OrderMaterial -> command(0, 1, 10, used = Consumption(material.materialId, q(used))) }
        assertEquals(listOf(glue.materialId to "6"), debit(tenGlued("1", glue)))
        assertEquals(listOf(glue.materialId to "3"), debit(tenGlued("-2", glue)))
        assertEquals(emptyList<Pair<UUID, String>>(), debit(tenGlued("-5", glue)))
        assertEquals(listOf(carton.materialId to "1", glue.materialId to "5"), debit(tenGlued("1", carton)))
        for (refused in listOf(tenGlued("-5.01", glue), tenGlued("-1", carton))) {
            val error = assertThrows<DomainError.Conflict> { debit(refused) }
            assertEquals("A sobra passa do consumo automático do material neste apontamento", error.message)
        }
    }

    /** A OS antiga, sem insumos nas peças, não baixa nada sozinha: segue só com o consumo informado pelo operador. */
    @Test fun anOldOrderWithoutInputsKeepsTheInformedConsumption() {
        val old = order.copy(pieces = order.pieces.map { it.copy(inputs = emptyList()) })
        assertEquals(emptyList<Any>(), lines(old, emptyList(), command(0, 0, 100)))
        val informed = lines(old, emptyList(), command(0, 0, 100, used = Consumption(painted.materialId, q("4"))))
        assertEquals(
            listOf(listOf(painted.materialId, painted.unitId, "4", "Placa branca pintada", "PL")),
            informed.map {
                listOf(it.materialId, it.unitId, it.quantity.toString(), it.name, it.unitCode)
            },
        )
        assertEquals(emptyMap<UUID, Any>(), old.inWork().automaticUse(listOf(report(0, 0, 100))))
        // Correção 1 da Fase 7: a OS antiga não tem baixa automática a mostrar, e a tela não oferece a sobra.
        assertEquals(listOf(null, null, null), RoutingProgress.of(old.inWork(), listOf(report(0, 0, 100))).materials.map { it.automatic })
        assertEquals("0", RoutingProgress.of(order.inWork(), emptyList()).materials.first().automatic.toString())
    }

    /**
     * Composição, 7.4: a OS mostra a baixa automática e os ajustes em separado. 70 Chalés cortados (4 PL), 10 montados com
     * sobra de 1 g (5 g automáticos) e a perda de 1 caixa. A reserva restante é a que o Estoque ainda guarda para a OS: a perda
     * que passou da reserva da caixa saiu do livre, e a caixa não tem reserva restante.
     */
    @Test fun theOrderShowsTheAutomaticUseAndTheAdjustmentsApart() {
        val work = order.inWork()
        val cut = listOf(recorded(work, emptyList(), StageCommand(0, 0, 70)))
        val mounted = listOf(recorded(work, cut, StageCommand(0, 1, 10, listOf(Consumption(glue.materialId, q("4")))))) + cut
        val reports = listOf(recorded(work, mounted, StageCommand(0, 1, 1, listOf(Consumption(carton.materialId, q("101")))))) + mounted
        val left = mapOf(painted.materialId to q("6"), glue.materialId to q("45.5"))
        val totals = RoutingProgress.of(work, reports, left).materials.map {
            listOf(it.name, it.automatic.toString(), it.adjusted.toString(), it.consumed.toString(), it.remaining.toString())
        }
        assertEquals(
            listOf(
                listOf("Caixa", "0", "101", "101", "0"),
                listOf("Placa branca pintada", "4", "0", "4", "6"),
                listOf("Cola", "5.5", "-1", "4.5", "45.5"),
            ),
            totals,
        )
    }

    /**
     * A caixa que sai na chegada das peças não é de apontamento nenhum. 10 Chalés montados com a perda de 2 caixas; as Casinhas que
     * faltavam chegam do terceiro ou prontas do estoque e levam as 10 caixas. A OS segue com a perda de 2, sem sobra: das 10
     * necessárias mais 2, com 6 cobertas, faltam 6.
     */
    @Test fun theBoxThatLeavesOnArrivalIsNoLeftoverAndHidesNoLoss() {
        val short = village(10, "10").copy(shortages = listOf(MaterialShortage(carton.materialId, carton.name, "CX", q("4"))))
        val waiting = short.inWork()
        val cut = listOf(recorded(waiting, emptyList(), StageCommand(0, 0, 10)))
        val reports = listOf(recorded(waiting, cut, StageCommand(0, 1, 10, listOf(Consumption(carton.materialId, q("2")))))) + cut
        fun shown(work: OrderInWork) = RoutingProgress.of(work, reports, covered = mapOf(carton.materialId to q("6")))
            .materials.first { it.materialId == carton.materialId }
            .let { used -> listOf(used.automatic, used.adjusted, used.consumed, used.shortage).map { it.toString() } }
        val arrivals = listOf(
            waiting.returning(step(1, 0, 20, 20)),
            waiting.receiving(listOf(StockPart(UUID.randomUUID(), 1, 1, 20, null))),
        )
        for (work in arrivals) {
            assertEquals("10", StockParts.directDebit(waiting, work, reports).single().quantity.toString())
            assertEquals(listOf("0", "2", "2", "6"), shown(work))
        }
        assertEquals(listOf("0", "2", "2", "6"), shown(waiting))
    }

    /**
     * Correção 1 da Fase 7: a perda líquida da OS (os ajustes somados, nunca abaixo de zero) entra como necessidade. OS de 100
     * Vilas liberada com falta de 4 PL (10 necessárias, 6 reservadas): depois de 2 PL de perda faltam 6, e a fila do Estoque
     * pede 12 para cobrir também a perda. A sobra não diminui a necessidade; na OS antiga o ajuste é o consumo informado.
     */
    @Test fun theNetLossOfTheOrderIsAddedToItsShortage() {
        val short = order.copy(shortages = listOf(MaterialShortage(painted.materialId, painted.name, "PL", q("4"))))
        val reserved = mapOf(painted.materialId to q("6"))
        val lost = mapOf(painted.materialId to q("2"))
        fun remaining(order: ProductionOrder, reserved: Map<UUID, Quantity>, adjusted: Map<UUID, Quantity>) =
            order.remaining(reserved, adjusted).map { it.quantity.toString() }
        assertEquals(listOf("4"), remaining(short, reserved, emptyMap()))
        assertEquals(listOf("6"), remaining(short, reserved, lost))
        assertEquals(listOf("12"), short.waiting(setOf(painted.materialId), lost).map { it.required.toString() })
        assertEquals(listOf("4"), remaining(short, reserved, mapOf(painted.materialId to q("-1"))))
        assertEquals(emptyList<String>(), remaining(short, mapOf(painted.materialId to q("12")), lost))
        val old = short.copy(pieces = short.pieces.map { it.copy(inputs = emptyList()) })
        assertEquals(listOf("4"), remaining(old, reserved, lost))
        assertEquals(listOf("10"), old.waiting(setOf(painted.materialId), lost).map { it.required.toString() })
    }

    /**
     * Correção 1 da Fase 7 (decisão do controlador): o item direto do produto (a caixa) sai sozinho na última etapa, pelos kits
     * que o roteiro terminou, com conta cumulativa. 40 Chalés montados e 60 Casinhas cortadas terminam 30 kits; mais 20 Casinhas
     * terminam 40, e saem 10 caixas. A sobra da caixa vale nesse apontamento; a OS inteira baixa as 100 caixas reservadas.
     */
    @Test fun theDirectItemLeavesAtTheLastStepByTheFinishedKits() {
        val before = listOf(report(0, 0, 100), report(0, 1, 40), report(1, 0, 60))
        assertEquals(listOf(carton.materialId to "10"), debit(command(1, 0, 20), before))
        val leftover = command(1, 0, 20, used = Consumption(carton.materialId, q("-3")))
        assertEquals(listOf(carton.materialId to "7"), debit(leftover, before))
        assertEquals(listOf(glue.materialId to "5"), debit(command(0, 1, 10), before))
        val all = listOf(report(0, 0, 100), report(0, 1, 100), report(1, 0, 200))
        assertEquals("100", order.inWork().automaticUse(all)[carton.materialId]?.stripTrailingZeros()?.toPlainString())
    }

    /** Todas as ordens das [events]. */
    private fun <T> orders(events: List<T>): List<List<T>> =
        if (events.isEmpty()) listOf(emptyList()) else events.flatMap { first -> orders(events - first).map { listOf(first) + it } }

    /** O que chega à OS: um apontamento da fábrica ou uma devolução do terceiro. */
    private sealed interface Arrival {
        data class Factory(val piece: Int, val step: Int, val done: Int) : Arrival

        data class Partner(val piece: Int, val step: Int, val returned: Long) : Arrival
    }

    /** A mesma Vila num lote de [lot], que leva um corte inteiro de cada peça (4 PL), a cola dos Chalés e [boxes] caixas. */
    private fun village(lot: Int, boxes: String): ProductionOrder {
        val used = Quantity.of("0.5".toBigDecimal() * lot.toBigDecimal())
        val materials = listOf(carton.copy(required = q(boxes)), painted.copy(required = q("4")), glue.copy(required = used))
        return order.copy(quantity = lot, materials = materials)
    }

    /** A etapa que o terceiro faz: da peça [piece] ou, no índice depois das duas da Vila, do produto. */
    private fun step(piece: Int, step: Int, sent: Long, returned: Long): PartnerStep {
        val target = if (piece == order.pieces.size) StepTarget.Product(step) else StepTarget.Piece(piece, step)
        return PartnerStep(target, sent, returned, 0, Money.ZERO)
    }

    /** As caixas que cada chegada leva, na ordem: o apontamento, pelo previsto; a devolução, pelos kits que ela completa. */
    private fun boxes(work: OrderInWork, reports: List<StageReport>, arrivals: List<Arrival>): List<BigDecimal> {
        var now = work
        var recorded = reports
        return arrivals.map { arrival ->
            when (arrival) {
                is Arrival.Factory -> MaterialUse.planned(now, recorded, command(arrival.piece, arrival.step, arrival.done))
                    .also { recorded = listOf(report(arrival.piece, arrival.step, arrival.done)) + recorded }[carton.materialId]
                    ?: BigDecimal.ZERO

                is Arrival.Partner -> {
                    val before = now
                    now = now.returning(step(arrival.piece, arrival.step, 0, arrival.returned))
                    StockParts.directDebit(before, now, recorded).sumOf { it.quantity.value }
                }
            }
        }
    }

    /** A soma das caixas em cada ordem das [arrivals], sem repetir, e nenhuma baixa negativa. */
    private fun totals(work: OrderInWork, reports: List<StageReport>, arrivals: List<Arrival>): Set<String> =
        orders(arrivals).map { sequence ->
            val left = boxes(work, reports, sequence)
            assertTrue(left.all { it.signum() >= 0 }, "$sequence: $left")
            Quantity.of(left.fold(BigDecimal.ZERO, BigDecimal::add)).toString()
        }.toSet()

    /**
     * Decisão de 30/12/2026: a caixa sai por kit completo, com quem o completa. O terceiro monta 4 dos 10 Chalés e a fábrica, 6, com
     * as Casinhas em dois apontamentos: em toda ordem saem as 10 caixas da OS. Com 1 caixa para 7 kits, o arredondamento de cada
     * baixa também fecha em 1.
     */
    @Test fun theOrderOfPartnerAndFactoryNeverChangesTheTotal() {
        fun totals(lot: Int, partner: Long, required: String): Set<String> {
            val arrivals = listOf(
                Arrival.Factory(0, 1, lot - partner.toInt()),
                Arrival.Partner(0, 1, 1),
                Arrival.Partner(0, 1, partner - 1),
                Arrival.Factory(1, 0, lot),
                Arrival.Factory(1, 0, lot),
            )
            return totals(village(lot, required).inWork(partner = listOf(step(0, 1, partner, 0))), listOf(report(0, 0, lot)), arrivals)
        }
        assertEquals(setOf("10"), totals(10, 4, "10"))
        assertEquals(setOf("1"), totals(7, 3, "1"))
    }

    /**
     * Com roteiro do produto, a caixa da unidade que o terceiro embala é dele (decisão de 22/12/2026): a fábrica embala 4 das 7 e
     * leva a parte das 4, a mesma antes, no meio ou depois da devolução.
     */
    @Test fun theBoxOfTheUnitThePartnerPacksIsHisInAnyOrder() {
        val packed = village(7, "1").copy(productSteps = listOf(RouteStep("Embalagem")))
        val made = listOf(report(1, 0, 14), report(0, 1, 7), report(0, 0, 7))
        val arrivals = listOf(Arrival.Factory(2, 0, 2), Arrival.Partner(2, 0, 3), Arrival.Factory(2, 0, 2))
        assertEquals(setOf("0.571429"), totals(packed.inWork(partner = listOf(step(2, 0, 3, 0))), made, arrivals))
    }

    /**
     * A OS aberta de antes da regra: 10 Chalés montados e 8 Casinhas já devolvidas, que completaram 4 kits sem levar caixa. A
     * devolução das outras 12 leva só as caixas dos 6 kits que ela completa: nada volta, nada sai duas vezes, e a reserva das 4
     * segue na OS até o encerramento.
     */
    @Test fun anOrderOpenBeforeTheRulePaysOnlyTheKitsCompletedFromNowOn() {
        val mounted = listOf(report(0, 1, 10), report(0, 0, 10))
        val work = village(10, "10").inWork(partner = listOf(step(1, 0, 20, 8)))
        assertEquals(listOf("6"), boxes(work, mounted, listOf(Arrival.Partner(1, 0, 12))).map { Quantity.of(it).toString() })
        assertEquals(emptyList<Any>(), StockParts.directDebit(work, work, mounted))
    }

    /**
     * O estorno devolve o que o apontamento levou. As Casinhas do terceiro completaram os kits e levaram as caixas: estornar o
     * Chalé, que não levou nenhuma, desfaria esses kits e o novo apontamento as levaria de novo. Quando a devolução vem antes e
     * o Chalé leva as caixas, o estorno dele vale.
     */
    @Test fun theReversalThatUndoesKitsThePartnerPaidIsRefused() {
        val back = village(10, "10").inWork(partner = listOf(step(1, 0, 20, 20)))
        fun reverses(chalets: StageReport) =
            RoutingProgress.acceptsReversal(back, listOf(chalets, report(0, 0, 10)), emptyMap(), UUID.randomUUID(), chalets.requestId) { 0 }
        val refusal = assertThrows<DomainError.Conflict> { reverses(report(0, 1, 10)) }
        assertEquals(
            "As peças devolvidas pelo terceiro já completaram unidades com este apontamento, e essa entrada não se estorna: " +
                "lance no estoque de peças as que faltam, como Perda confirmada, " +
                "e a diferença de material como perda ao encerrar a OS",
            refusal.message,
        )
        assertTrue(reverses(report(0, 1, 10, used = arrayOf(Consumption(carton.materialId, q("10"))))))
    }

    /**
     * Auditoria de UI, 22/12: o material que é insumo de uma peça e também item direto do produto sai nas duas contas. Com mais
     * 0,2 g de cola e 1 placa por kit direto no produto, a etapa leva só a parte da peça, a última etapa leva a direta dos kits
     * que terminou, e a OS inteira baixa o que reservou (70 g e 110 PL).
     */
    @Test fun theMaterialThatIsAnInputAndADirectItemLeavesInBothParts() {
        val both = order.copy(
            materials = listOf(carton, painted.copy(required = q("110")), glue.copy(perKit = q("0.7"), required = q("70"))),
        )
        fun leaves(reports: List<StageReport>, command: StageCommand) =
            lines(both, reports, command).associate { it.materialId to it.quantity.toString() }
        val cut = listOf(report(0, 0, 100), report(1, 0, 200))
        assertEquals(mapOf(painted.materialId to "4"), leaves(emptyList(), command(0, 0, 100)))
        assertEquals(
            mapOf(carton.materialId to "10", painted.materialId to "10", glue.materialId to "7"),
            leaves(cut, command(0, 1, 10)),
        )
        val whole = both.inWork().automaticUse(cut + report(0, 1, 100)).mapValues { Quantity.of(it.value).toString() }
        assertEquals(mapOf(carton.materialId to "100", painted.materialId to "110", glue.materialId to "70"), whole)
    }
}
