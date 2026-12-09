package erp.production.application

import erp.access.api.PlantAccess
import erp.engineering.api.ProductionCatalog
import erp.production.api.StageHourlyRates
import erp.production.api.StageReport
import erp.production.domain.ExcessCost
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.stock.api.PartStockEntries
import erp.stock.api.StockedParts
import org.springframework.stereotype.Component
import java.util.UUID

/** O excedente que o apontamento manda ao estoque de peças: o custo da OS (Decisão 5) e a entrada no Estoque. */
@Component
class ExcessEntries(
    private val catalog: ProductionCatalog,
    private val reports: StageReports,
    private val rates: StageHourlyRates,
    private val entries: PartStockEntries,
) {
    /**
     * Na transação do apontamento, depois da trava da OS e antes da baixa dos materiais (OS → peças → materiais). A peça é a
     * da linha do roteiro, ou a da ficha publicada na OS antiga; o custo conta o apontamento novo ([request], com os
     * [materials] dele) sobre os gravados [before]. Só o excedente que vai ao estoque ([RoutingProgress.excessStock]) entra.
     */
    fun enter(
        access: PlantAccess,
        order: ProductionOrder,
        before: List<StageReport>,
        materials: List<ReportMaterial>,
        request: UUID,
        command: StageCommand,
    ) {
        if (!RoutingProgress.excessStock(order, command)) return
        val plant = access.plant
        val part = order.partOf(command.pieceIndex) { catalog.sheet(access.group, order.productId, order.version).pieces.map { it.partId } }
        val used = reports.materials(plant, order.id)
        val cost = ExcessCost.entering(order, before, used, materials, request, command, rates.rates(plant))
        val stage = ExcessCost.stage(order, command.pieceIndex, command.stepIndex)
        entries.stock(plant, StockedParts(request, order.id, part, stage, command.excess, cost), access.actor)
    }
}
