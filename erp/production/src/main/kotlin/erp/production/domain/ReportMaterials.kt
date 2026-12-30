package erp.production.domain

import erp.production.api.Consumption
import erp.production.api.StageReport
import erp.shared.kernel.Quantity
import erp.shared.kernel.UnitCost
import erp.shared.kernel.conflict
import erp.shared.kernel.forbidden
import erp.stock.api.ReservationLine
import java.math.BigDecimal
import java.util.UUID

/** Um material do apontamento: o previsto da baixa automática, o real que saiu do estoque e o custo médio daquele momento. */
data class ReportMaterial(val materialId: UUID, val planned: Quantity, val actual: Quantity, val unitCost: UnitCost? = null)

/**
 * Consumo real do apontamento (Economia). O previsto de cada material é o que a baixa automática levaria ([MaterialUse.planned]);
 * o real é o da lista do operador. O material previsto que a lista omite sai pelo previsto; o zero digitado não consome. O
 * objeto único da versão anterior ([StageCommand.adjustment]) é o ajuste com sinal sobre o previsto do material dele.
 */
object ReportMaterials {
    /**
     * Previsto e real de cada material da OS no [command], sobre os apontamentos já gravados [reports]. Sem [wholePlant], o
     * operador do setor só informa material previsto na etapa: o deste apontamento ou o que o Kanban mostrou nela
     * (`StageProgress.planned`, o do disponível inteiro), que a tela preenche mesmo quando este apontamento não leva nada dele.
     */
    fun of(work: OrderInWork, reports: List<StageReport>, command: StageCommand, wholePlant: Boolean = true): List<ReportMaterial> {
        val planned = MaterialUse.planned(work, reports, command)
        val typed = command.consumption.associate { it.materialId to it.quantity.value }
        val adjustment = command.adjustment
        val materials = work.order.materials.mapNotNull { material ->
            val id = material.materialId
            val expected = planned[id] ?: BigDecimal.ZERO
            val real = typed[id] ?: adjustment?.takeIf { it.materialId == id }?.let { expected + it.quantity.value } ?: expected
            if (real.signum() < 0) conflict("A sobra passa do consumo automático do material neste apontamento")
            ReportMaterial(id, Quantity.of(expected), Quantity.of(real)).takeUnless { expected.signum() == 0 && real.signum() == 0 }
        }
        if (!wholePlant) {
            val shown = RoutingProgress.of(work, reports).pieces.firstOrNull { it.pieceIndex == command.pieceIndex }
                ?.steps?.firstOrNull { it.stepIndex == command.stepIndex }?.planned.orEmpty().map { it.materialId }
            val step = materials.filter { it.planned > Quantity.ZERO }.map { it.materialId }.toSet() + shown
            if ((typed.keys + listOfNotNull(adjustment?.materialId)).any { it !in step }) forbidden()
        }
        return materials
    }

    /** A baixa do estoque: o real de cada material que consumiu algo, na ordem dos materiais da OS. */
    fun debit(order: ProductionOrder, materials: List<ReportMaterial>): List<ReservationLine> {
        val actual = materials.associate { it.materialId to it.actual }
        return order.materials.mapNotNull { material ->
            actual[material.materialId]?.takeIf { it > Quantity.ZERO }?.let {
                ReservationLine(material.materialId, material.unitId, it, material.name, material.unitCode)
            }
        }
    }

    /** De cada material da OS, a soma do que [lines] dá em cada um dos [reports]: o consumo real ou o previsto. */
    fun total(order: ProductionOrder, reports: List<StageReport>, lines: (StageReport) -> List<Consumption>): Map<UUID, Quantity> {
        val uses = reports.flatMap(lines).groupBy({ it.materialId }, { it.quantity })
        return order.materials.associate { it.materialId to uses[it.materialId].orEmpty().fold(Quantity.ZERO, Quantity::plus) }
    }

    /** O consumo de um apontamento sem os materiais zerados, para comparar a repetição em qualquer ordem da lista. */
    fun used(consumption: List<Consumption>): Map<UUID, Quantity> =
        consumption.filterNot { it.quantity.isZero }.associate { it.materialId to it.quantity }
}
