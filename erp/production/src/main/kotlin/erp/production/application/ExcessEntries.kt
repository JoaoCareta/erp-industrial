package erp.production.application

import erp.access.api.PlantAccess
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.ProductionCatalog
import erp.production.api.StageHourlyRates
import erp.production.domain.ExcessCost
import erp.production.domain.ExcessLabor
import erp.production.domain.ProductionOrder
import erp.production.domain.ReportMaterial
import erp.production.domain.RoutingProgress
import erp.production.domain.StageCommand
import erp.production.domain.StageReport
import erp.stock.api.AssemblyStock
import erp.stock.api.production.PartStockEntries
import erp.stock.api.production.StockedParts
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.util.UUID

/** O excedente que o apontamento manda ao estoque de peças: o custo da OS e a entrada no Estoque. */
@Component
class ExcessEntries(
    private val catalog: ProductionCatalog,
    private val compositions: CompositionCatalog,
    private val reports: StageReports,
    private val rates: StageHourlyRates,
    private val entries: PartStockEntries,
    private val assembly: AssemblyStock,
) {
    /**
     * Trava a peça que o excedente do [command] leva ao estoque, antes dos materiais (OS → peças → materiais), e a devolve: a da
     * linha do roteiro, ou a da ficha publicada na OS antiga. Só o excedente que vai ao estoque ([RoutingProgress.excessStock])
     * tem peça.
     */
    fun lock(access: PlantAccess, order: ProductionOrder, command: StageCommand): UUID? {
        if (!RoutingProgress.excessStock(order, command)) return null
        val part = order.partOf(command.pieceIndex) { catalog.sheet(access.group, order.productId, order.version).pieces.map { it.partId } }
        assembly.lockParts(access.plant, listOf(part))
        return part
    }

    /**
     * Na transação do apontamento, com a [part] já travada ([lock]) e antes da baixa dos materiais. O custo conta o apontamento
     * novo ([request], com os [materials] dele) sobre os gravados [before], com os minutos por peça da ficha congelada da peça.
     */
    fun enter(
        access: PlantAccess,
        order: ProductionOrder,
        before: List<StageReport>,
        materials: List<ReportMaterial>,
        request: UUID,
        command: StageCommand,
        part: UUID,
    ) {
        val plant = access.plant
        val used = reports.materials(plant, order.id)
        val labor = ExcessLabor(rates.rates(plant), minutesPerPiece(access, order, part))
        val cost = ExcessCost.entering(order, before, used, materials, request, command, labor)
        val stage = ExcessCost.stage(order, command.pieceIndex, command.stepIndex)
        entries.stock(access.group, plant, StockedParts(request, order.id, part, stage, command.excess, cost), access.actor)
    }

    /** Os minutos por peça da ficha congelada na versão da OS, como o custo do kit os soma; nulo no formato antigo. */
    private fun minutesPerPiece(access: PlantAccess, order: ProductionOrder, part: UUID): Map<String, BigDecimal>? =
        compositions.kit(access.group, order.productId, order.version).parts.firstOrNull { it.itemId == part }
            ?.stageMinutes?.mapValues { it.value.value }
}
