package erp.production.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.production.api.FinishedBalance
import erp.production.api.KitReceiving
import erp.production.api.OrderView
import erp.production.api.PartnerStep
import erp.production.api.StageReport
import erp.production.domain.KitCheck
import erp.production.domain.OrderInWork
import erp.production.domain.ProductionOrder
import erp.production.domain.ReceiptPolicy
import erp.production.domain.SeparatedKits
import erp.production.domain.finishedProducts
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.AssemblyStock
import erp.stock.api.FinishedStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Conferência física: kits acabados entram no estoque de acabados e intermediários entram no razão de materiais. */
@Service
class ReceiptService(
    private val query: ReceiptQuery,
    private val progress: OrderProgress,
    private val entries: KitEntries,
    private val intermediates: IntermediateReceipts,
    private val reports: StageReports,
    private val boxes: StockPartBoxes,
    private val events: ApplicationEventPublisher,
) : KitReceiving {
    override fun balance(plant: PlantId, order: OrderView): FinishedBalance = query.balance(plant, order)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun receiveExternal(plant: PlantId, order: UUID, request: UUID, quantity: Int, actor: Actor, actorName: String) =
        receiveKits(plant, progress.order(plant, order, lock = true), request, KitCheck(quantity), actor, actorName, external = true)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun loseExternal(plant: PlantId, order: UUID, lost: Int) {
        if (lost == 0) return
        entries.lose(plant, progress.order(plant, order, lock = true), reports.forOrder(plant, order))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun returnPieces(group: GroupId, plant: PlantId, order: UUID, returned: PartnerStep?, delivery: UUID, actor: Actor) {
        if (returned == null) return
        boxes.debit(group, plant, progress.order(plant, order, lock = true), reports.forOrder(plant, order), returned, delivery, actor)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun <T> revising(plant: PlantId, order: UUID, change: () -> T): T = entries.revising(plant, order, change)

    /**
     * A ficha fixada na OS define o destino da conferência. Apenas unidades aprovadas entram no estoque. Na OS de unidades com
     * roteiro do produto, a conferência também aponta as perdidas depois dele (A1).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun receive(plant: PlantId, id: UUID, request: UUID, quantity: Int, lost: Int, actor: Actor, actorName: String): ReceiptTotals {
        val work = progress.order(plant, id, lock = true)
        val order = work.order
        val recorded = reports.forOrder(plant, order.id)
        val output = order.output
        if (output == null) {
            ReceiptPolicy.requireKitEntry(quantity, lost, order.finishedLossAllowed)
            receiveKits(plant, work, request, KitCheck(quantity, lost), actor, actorName, external = false)
        } else {
            intermediates.receive(plant, work, output, IntermediateEntry(request, quantity, lost), recorded, actor, actorName)
        }
        return query.totals(plant, progress.refreshed(plant, work), recorded)
    }

    /**
     * Entradas internas e entregas externas de kits compartilham o mesmo limite e bloqueio da OS. A repetição da chave não grava
     * ([ReceiptQuery.accepts]).
     */
    private fun receiveKits(
        plant: PlantId,
        work: OrderInWork,
        request: UUID,
        entry: KitCheck,
        actor: Actor,
        actorName: String,
        external: Boolean,
    ): FinishedBalance {
        val order = work.order
        entries.lock(plant, order)
        val reported = reports.forOrder(plant, order.id)
        if (!query.accepts(plant, work, request, entry, reported, external)) return query.balance(plant, work, reported)
        entries.receive(plant, work, request, entry, reported, actor, actorName)
        if (!external) events.publishEvent(KitsReceived(plant, order.id, entry.quantity, entry.lost))
        return query.balance(plant, work, reported)
    }
}

/** O que a conferência dos kits grava na Produção e no Estoque. Roda na transação dela, com a OS travada. */
@Component
class KitEntries(
    private val receipts: KitReceiptRepository,
    private val progress: OrderProgress,
    private val assembly: AssemblyStock,
    private val finished: FinishedStock,
    private val route: SeparatedKitRoute,
    private val audit: OperationAudit,
    private val settled: SettledParts,
) {
    /** A [change] de Terceiros na OS [order], com o total das peças das encerradas junto ([SettledParts.revise]). */
    fun <T> revising(plant: PlantId, order: UUID, change: () -> T): T = settled.revise(plant, order, change)

    /** O saldo do produto e, no kit, os dos produtos dele travam antes de qualquer leitura, como na recontagem ([RecountStock.lock]). */
    fun lock(plant: PlantId, order: ProductionOrder) = finished.lock(plant, order.finishedProducts())

    /** A conferência [entry]: as aprovadas ([check]) e, depois, as perdidas. */
    fun receive(
        plant: PlantId,
        work: OrderInWork,
        request: UUID,
        entry: KitCheck,
        reported: List<StageReport>,
        actor: Actor,
        actorName: String,
    ) {
        check(plant, work, request, entry.quantity, actor, actorName, reported)
        lose(plant, work, request, entry.lost, actor, actorName, reported)
    }

    /** Os kits que a OS perdeu saem das separações dela ([SeparatedKitRoute.lose]). */
    fun lose(plant: PlantId, work: OrderInWork, reported: List<StageReport>) = route.lose(plant, work, reported)

    /** As unidades conferidas entram no estoque de acabados e conferem as separações; a conferência só de perdas não grava linha. */
    private fun check(
        plant: PlantId,
        work: OrderInWork,
        request: UUID,
        quantity: Int,
        actor: Actor,
        actorName: String,
        reported: List<StageReport>,
    ) {
        if (quantity == 0) return
        val order = work.order
        receipts.insert(plant, order.id, request, quantity, actor, actorName)
        val separated = SeparatedKits.checkable(work, reported, quantity)
        assembly.receive(plant, order.id, request, quantity, separated)
        finished.receive(plant, order.productId, quantity)
    }

    /**
     * A perda depois do roteiro (A1) fica na tabela dela, com a chave da conferência, e vai às separações como uma perda na
     * última etapa do roteiro do produto ([SeparatedKitRoute.lose]): os produtos do kit voltam ao disponível de acabados, e as
     * peças separadas contam como usadas. Não baixa material, já apontado nas etapas, e vai ao Histórico de acessos.
     */
    private fun lose(
        plant: PlantId,
        work: OrderInWork,
        request: UUID,
        lost: Int,
        actor: Actor,
        actorName: String,
        reported: List<StageReport>,
    ) {
        if (lost == 0) return
        val order = work.order
        receipts.insertLoss(plant, order.id, request, lost, actor, actorName)
        lose(plant, progress.refreshed(plant, work), reported)
        val why = "OS ${order.number}: perda de $lost unidades depois do roteiro"
        audit.record(actor, AuditedOperation.ORDER_FINISHED_LOSS, "$plant/${order.id}", why)
    }
}
