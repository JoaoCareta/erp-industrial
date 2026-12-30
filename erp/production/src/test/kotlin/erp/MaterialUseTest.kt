package erp

import erp.production.api.Consumption
import erp.production.api.MaterialShortage
import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.api.StageReport
import erp.production.domain.MaterialUse
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.shared.kernel.DomainError
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
        val totals = MaterialUse.automatic(order.inWork(), reports)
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
        assertEquals(emptyMap<UUID, Any>(), MaterialUse.automatic(old.inWork(), listOf(report(0, 0, 100))))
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
        val reports = listOf(
            report(0, 0, 70, 0, Consumption(painted.materialId, q("4"))),
            report(0, 1, 10, 0, Consumption(glue.materialId, q("4"))),
            report(0, 1, 1, 0, Consumption(glue.materialId, q("0.5")), Consumption(carton.materialId, q("101"))),
        )
        val left = mapOf(painted.materialId to q("6"), glue.materialId to q("45.5"))
        val totals = RoutingProgress.of(order.inWork(), reports, left).materials.map {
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
        assertEquals("100", MaterialUse.automatic(order.inWork(), all)[carton.materialId]?.stripTrailingZeros()?.toPlainString())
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
        val whole = MaterialUse.automatic(both.inWork(), cut + report(0, 1, 100)).mapValues { Quantity.of(it.value).toString() }
        assertEquals(mapOf(carton.materialId to "100", painted.materialId to "110", glue.materialId to "70"), whole)
    }
}
