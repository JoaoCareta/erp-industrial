package erp

import erp.production.api.OrderMaterial
import erp.production.api.OrderPiece
import erp.production.api.PieceInput
import erp.production.domain.Consumption
import erp.production.domain.PlannedMaterial
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.ReportMaterials
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.Quantity
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.util.UUID

/**
 * Economia: o apontamento grava o previsto da baixa automática e o consumo real da lista. A OS de 10 kits leva 2 Casas por kit,
 * com 0,1 L de tinta por kit na Pintura, e o roteiro do produto com 0,05 L de verniz por kit na Embalagem; a cola é da OS e
 * não é de etapa nenhuma.
 */
@Tag("unit")
class ReportMaterialsTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val paint = OrderMaterial(UUID.randomUUID(), "Tinta", UUID.randomUUID(), "L", q("0.1"), q("1"))
    private val varnish = OrderMaterial(UUID.randomUUID(), "Verniz", UUID.randomUUID(), "L", q("0.05"), q("0.5"))
    private val glue = OrderMaterial(UUID.randomUUID(), "Cola", UUID.randomUUID(), "G", q("1"), q("10"))
    private val house = OrderPiece("Casa", 2, listOf(RouteStep("Corte"), RouteStep("Pintura", parameters = listOf(uses(paint, "0.1")))))
    private val order = ProductionOrder(
        UUID.randomUUID(), 1, UUID.randomUUID(), "K", "Kit", 1, 10, now, now, listOf(house), listOf(paint, varnish, glue),
        productSteps = listOf(RouteStep("Embalagem", parameters = listOf(uses(varnish, "0.05")))),
    )
    private val painting = StageCommand(0, 1, 6, lost = 2)

    private fun q(text: String) = Quantity.of(text.toBigDecimal())

    private fun uses(material: OrderMaterial, perKit: String) =
        StepParameter(ParameterKind.MATERIAL, material.name, materialId = material.materialId, quantity = perKit.toBigDecimal())

    private fun use(material: OrderMaterial, quantity: String) = Consumption(material.materialId, q(quantity))

    private fun of(command: StageCommand, wholePlant: Boolean = true) = ReportMaterials.of(order.inWork(), emptyList(), command, wholePlant)

    private fun recorded(vararg used: Consumption) = StageReport(UUID.randomUUID(), 0, 1, 6, used.toList(), "Ana", now, 2)

    /** 6 Casas pintadas e 2 perdidas gastam 0,4 L (0,1 ÷ 2 × 8); 3 kits embalados, 0,15 L de verniz. */
    @Test fun plannedFollowsCompletedAndLostPieces() {
        assertEquals(listOf(ReportMaterial(paint.materialId, q("0.4"), q("0.4"))), of(painting))
        assertEquals(listOf(ReportMaterial(varnish.materialId, q("0.15"), q("0.15"))), of(StageCommand(1, 0, 3)))
        val typed = of(painting.copy(consumption = listOf(use(paint, "0"), use(glue, "2"))))
        assertEquals(listOf(ReportMaterial(paint.materialId, q("0.4"), q("0")), ReportMaterial(glue.materialId, q("0"), q("2"))), typed)
        assertEquals(emptyList<ReportMaterial>(), of(StageCommand(0, 0, 4)))
    }

    /** O objeto único da versão anterior soma o ajuste ao previsto; a sobra não passa do previsto. */
    @Test fun theLegacyAdjustmentChangesThePlanned() {
        assertEquals(q("0.5"), of(painting.copy(adjustment = use(paint, "0.1"))).single().actual)
        assertEquals(q("0"), of(painting.copy(adjustment = use(paint, "-0.4"))).single().actual)
        assertThrows<DomainError.Conflict> { of(painting.copy(adjustment = use(paint, "-0.5"))) }
        val lines = ReportMaterials.debit(order, of(painting.copy(adjustment = use(glue, "3"))))
        assertEquals(listOf(paint.materialId to "0.4", glue.materialId to "3"), lines.map { it.materialId to it.quantity.toString() })
    }

    @Test fun repeatedMaterialInOneReportIsRefused() {
        val before = RoutingProgress.of(order.inWork(), emptyList())
        val twice = painting.copy(consumption = listOf(use(paint, "1"), use(paint, "2")))
        val error = assertThrows<DomainError.Conflict> { RoutingProgress.accepts(order.inWork(), before, UUID.randomUUID(), twice) }
        assertEquals("Material repetido no apontamento", error.message)
        val outside = painting.copy(consumption = listOf(Consumption(UUID.randomUUID(), q("1"))))
        val missing = assertThrows<DomainError.Conflict> { RoutingProgress.accepts(order.inWork(), before, UUID.randomUUID(), outside) }
        assertEquals("Material ausente na ficha da OS", missing.message)
    }

    @Test fun emptyListIsAccepted() {
        val cut = StageCommand(0, 0, 4)
        assertTrue(RoutingProgress.accepts(order.inWork(), RoutingProgress.of(order.inWork(), emptyList()), UUID.randomUUID(), cut))
        assertEquals(emptyList<Any>(), ReportMaterials.debit(order, of(cut)))
    }

    /** A repetição compara o consumo real: a lista em outra ordem, o previsto omitido ou o ajuste antigo que dá o mesmo real. */
    @Test fun replayWithTheListInAnotherOrderIsTheSameReport() {
        val report = recorded(use(paint, "0.5"), use(glue, "1"))
        val before = RoutingProgress.of(order.inWork(), listOf(report))
        fun accepts(command: StageCommand) = RoutingProgress.accepts(order.inWork(), before, report.requestId, command)
        assertFalse(accepts(painting.copy(consumption = listOf(use(glue, "1"), use(paint, "0.5")))))
        assertFalse(accepts(painting.copy(consumption = listOf(use(paint, "0.50"), use(glue, "1"), use(varnish, "0")))))
        assertThrows<DomainError.Conflict> { accepts(painting.copy(consumption = listOf(use(glue, "1")))) }
        assertThrows<DomainError.Conflict> { accepts(painting.copy(quantity = 5, consumption = listOf(use(paint, "0.5"), use(glue, "1")))) }
        val planned = recorded(use(paint, "0.4"))
        val legacy = recorded(use(paint, "0.5"))
        val history = RoutingProgress.of(order.inWork(), listOf(planned, legacy))
        assertFalse(RoutingProgress.accepts(order.inWork(), history, planned.requestId, painting))
        assertFalse(RoutingProgress.accepts(order.inWork(), history, legacy.requestId, painting.copy(adjustment = use(paint, "0.1"))))
    }

    @Test fun remainingReserveNeverGoesBelowZero() {
        val report = recorded(use(paint, "1.5")).copy(planned = listOf(use(paint, "0.4")))
        val material = RoutingProgress.of(order.inWork(), listOf(report)).materials.first()
        val shown = listOf(material.consumed, material.remaining, material.automatic, material.adjusted).map { it.toString() }
        assertEquals(listOf("1.5", "0", "0.4", "1.1"), shown)
    }

    /**
     * O Kanban preenche o apontamento com o previsto do servidor: cada etapa traz o que a baixa automática leva se todo o
     * disponível for apontado. 20 Casas cortadas deixam 20 para a Pintura (1 L de tinta); 8 pintadas, 4 kits para a Embalagem
     * (0,2 L de verniz). Etapa sem material, ou sem disponível, não traz nada.
     */
    @Test fun eachStepCarriesThePlannedOfItsAvailable() {
        val cut = StageReport(UUID.randomUUID(), 0, 0, 20, emptyList(), "Ana", now)
        val painted = StageReport(UUID.randomUUID(), 0, 1, 8, emptyList(), "Ana", now)
        val work = RoutingProgress.of(order.inWork(), listOf(cut, painted))
        fun planned(piece: Int, step: Int) = work.pieces[piece].steps[step].planned
        assertEquals(listOf(PlannedMaterial(paint.materialId, "Tinta", "L", q("0.6"))), planned(0, 1))
        assertEquals(listOf(PlannedMaterial(varnish.materialId, "Verniz", "L", q("0.2"))), planned(1, 0))
        assertEquals(emptyList<PlannedMaterial>(), planned(0, 0))
        assertEquals(emptyList<PlannedMaterial>(), RoutingProgress.of(order.inWork(), emptyList()).pieces[0].steps[1].planned)
    }

    /**
     * O operador do setor informa o material que o Kanban lhe mostrou na etapa, mesmo quando este apontamento não leva nada
     * dele: com 5 Casas por placa e 1 já cortada, mais 2 não abrem placa nova, mas as 9 disponíveis abririam.
     */
    @Test fun sectorOperatorTypesTheMaterialTheBoardShowedForTheStep() {
        val plate = OrderMaterial(UUID.randomUUID(), "Placa", UUID.randomUUID(), "PL", q("0.2"), q("2"))
        val cut = OrderPiece("Casa", 1, listOf(RouteStep("Corte")), inputs = listOf(PieceInput(plate.materialId, "Corte", null, 5, 1)))
        val plates = order.copy(pieces = listOf(cut), materials = listOf(plate), productSteps = emptyList())
        val first = StageReport(UUID.randomUUID(), 0, 0, 1, emptyList(), "Ana", now)
        val typed = StageCommand(0, 0, 2, listOf(use(plate, "0.22")))
        val materials = ReportMaterials.of(plates.inWork(), listOf(first), typed, wholePlant = false)
        assertEquals(listOf(ReportMaterial(plate.materialId, q("0"), q("0.22"))), materials)
    }

    /** O operador de um setor informa só o material previsto na etapa; quem aponta na fábrica inteira, qualquer material da OS. */
    @Test fun sectorOperatorConsumesOnlyTheMaterialsOfTheStep() {
        assertEquals(q("0.3"), of(painting.copy(consumption = listOf(use(paint, "0.3"))), wholePlant = false).single().actual)
        assertThrows<DomainError.Forbidden> { of(painting.copy(consumption = listOf(use(glue, "1"))), wholePlant = false) }
        assertThrows<DomainError.Forbidden> { of(painting.copy(adjustment = use(glue, "1")), wholePlant = false) }
        assertEquals(2, of(painting.copy(consumption = listOf(use(glue, "1")))).size)
    }
}
