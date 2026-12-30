package erp

import erp.production.api.PartnerStep
import erp.production.domain.MaterialUse
import erp.production.domain.OrderInWork
import erp.production.domain.PartnerProgress
import erp.production.domain.ProductionOrder
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.stock.api.Separation
import java.math.BigDecimal
import java.util.UUID

/** A OS com o andamento do caso de teste; sem nada informado, a que ainda não tem separação, remessa nem perda. */
internal fun ProductionOrder.inWork(
    separations: List<Separation> = emptyList(),
    partner: List<PartnerStep> = emptyList(),
    finishedLost: Long = 0,
    parts: List<UUID?> = pieces.map { it.partId },
) = OrderInWork(this, separations, PartnerProgress(partner), finishedLost, parts)

/** A baixa automática da OS nos [reports], apontados nesta ordem: a soma do previsto de cada um sobre os anteriores. */
internal fun OrderInWork.automaticUse(reports: List<StageReport>): Map<UUID, BigDecimal> = reports.flatMapIndexed { index, report ->
    val command = StageCommand(
        report.pieceIndex,
        report.stepIndex,
        report.quantity,
        lost = report.lost,
        excess = report.excess,
        excessLost = report.excessLost,
        excessTo = report.excessTo,
    )
    MaterialUse.planned(this, reports.take(index), command).entries
}.groupBy({ it.key }, { it.value }).mapValues { (_, amounts) -> amounts.fold(BigDecimal.ZERO, BigDecimal::add) }
