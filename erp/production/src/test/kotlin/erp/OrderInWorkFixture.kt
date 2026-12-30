package erp

import erp.production.api.PartnerStep
import erp.production.domain.OrderInWork
import erp.production.domain.PartnerProgress
import erp.production.domain.ProductionOrder
import erp.stock.api.Separation

/** A OS com o andamento do caso de teste; sem nada informado, a que ainda não tem separação, remessa nem perda. */
internal fun ProductionOrder.inWork(
    separations: List<Separation> = emptyList(),
    partner: List<PartnerStep> = emptyList(),
    finishedLost: Long = 0,
) = OrderInWork(this, separations, PartnerProgress(partner), finishedLost)
