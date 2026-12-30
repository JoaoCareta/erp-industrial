package erp.costs.application

import erp.access.api.AuditedOperation
import erp.access.api.Authorizer
import erp.access.api.Correction
import erp.access.api.CorrectionAudit
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.PlantLock
import erp.costs.api.InternalCostEstimated
import erp.costs.api.StageRatesChanged
import erp.costs.domain.CostFields
import erp.costs.domain.CostRollup
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InternalCost
import erp.costs.domain.InternalEstimate
import erp.costs.domain.InternalValuation
import erp.costs.domain.LotUse
import erp.costs.domain.Quote
import erp.costs.domain.StageRates
import erp.engineering.api.CompositionCatalog
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedProduct
import erp.production.api.InternalCostGate
import erp.production.api.MaterialCosts
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.UnitCost
import erp.shared.kernel.forbidden
import erp.shared.kernel.keyed
import erp.shared.kernel.notFound
import erp.shared.kernel.plain
import erp.stock.api.InternalProductionStock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

interface InternalCostRepository {
    fun find(plant: PlantId, order: UUID): InternalCost?

    fun insert(plant: PlantId, order: UUID, unitCost: BigDecimal, source: String, actor: Actor)

    fun finalize(plant: PlantId, order: UUID, total: BigDecimal)

    fun correctEstimate(plant: PlantId, order: UUID, unitCost: BigDecimal, source: String)

    /** Custo unitário estimado das OS que já o registraram. */
    fun estimates(plant: PlantId, orders: Collection<UUID>): Map<UUID, BigDecimal>
}

/** R$/hora gravado por etapa do roteiro, por fábrica. */
interface StageRateRepository {
    fun stored(plant: PlantId): Map<String, BigDecimal>

    /** Grava ou substitui a taxa de cada etapa informada; as demais continuam como estão. */
    fun store(plant: PlantId, rates: Map<String, BigDecimal>)
}

/**
 * Simulação de preço de um kit a partir da ficha publicada e do preço em uso de cada matéria-prima em Compras; o produto intermediário
 * com ficha publicada entra pelo custo calculado dela ([ItemCostService.calculated]).
 */
@Service
class CostingService(
    private val sheets: ProductionCatalog,
    private val prices: PurchasePrices,
    private val itemCosts: ItemCostService,
    private val compositions: CompositionCatalog,
) {
    /** Só as fichas de kit: a de produto intermediário (e a antiga com destino) tem o custo calculado dela (composição, 6.1). */
    fun products(group: GroupId): List<PublishedProduct> = sheets.products(group).filter { it.outputUnitCode == null }

    fun stages(group: GroupId, product: UUID, version: Int): List<String> = sheets.sheet(group, product, version).steps()

    /** As etapas de todas as fichas vigentes (kit, peça e produto intermediário), para o R$/hora da fábrica ([CompositionCatalog.stages]). */
    fun stages(group: GroupId): List<String> = compositions.stages(group)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun simulate(group: GroupId, plant: PlantId, product: UUID, version: Int, input: Estimate, visible: CostFields): Quote {
        val sheet = sheets.sheet(group, product, version)
        // A conta usa a precisão cheia da versão (composição, 4.4): a ficha da OS leva a quantidade com as seis casas do estoque.
        val kit = compositions.kit(group, product, version)
        val (materials, minutes) = CostSimulation.routed(kit)
        // Sem custos visíveis a simulação não lê os preços de Compras: nenhum valor derivado deles chega à resposta.
        val method = keyed<PriceMethod>(input.method)?.takeIf { visible.costs }
        val ids = materials.map { it.materialId }.toSet()
        val unitCosts = method?.let { prices.unitCosts(group, plant, it, ids) }.orEmpty()
        // O produto do kit (ADR 0028) entra pelo custo calculado da ficha dele, como o produto intermediário.
        val calculated = method?.let { itemCosts.calculated(group, plant, it, ids) + itemCosts.products(group, plant, it, kit) }.orEmpty()
        return CostSimulation.quote(materials, sheet.steps(), minutes, input, unitCosts, visible, calculated)
    }
}

/** O R$/hora de cada etapa, por fábrica. */
@Service
class StageRateService(
    private val rates: StageRateRepository,
    private val audit: OperationAudit,
    private val plants: PlantLock,
    private val events: ApplicationEventPublisher,
) {
    /** Taxas gravadas da fábrica; quem não vê custos ([visible]) recebe a lista vazia, sem consulta. */
    fun rates(plant: PlantId, visible: CostFields): Map<String, String> {
        if (!visible.costs) return emptyMap()
        return rates.stored(plant).mapValues { it.value.toPlainString() }
    }

    /**
     * Só grava e audita as taxas que mudaram: calcular de novo com os mesmos valores não deixa rastro. O bloqueio da
     * fábrica vem antes da leitura, então a comparação é sempre com o valor gravado por último.
     */
    @Transactional
    fun save(plant: PlantId, input: Map<String, String>, actor: Actor) {
        plants.lock(plant)
        val stored = rates.stored(plant)
        val changed = StageRates.validate(input).filter { (stage, rate) -> stored[stage] != rate }
        if (changed.isEmpty()) return
        rates.store(plant, changed)
        audit.record(actor, AuditedOperation.STAGE_RATE_CHANGE, plant.value, StageRates.audited(changed))
        events.publishEvent(StageRatesChanged(plant, changed.keys))
    }
}

/**
 * O custo médio que a Produção grava no apontamento é o da simulação: o preço em uso de Compras, com o produto intermediário pelo
 * custo calculado.
 *
 * Limite: a Produção pede o custo só pelo material, sem a unidade da linha da OS, então aqui não há o que comparar. O preço está
 * na unidade da conta de estoque, a mesma da baixa; a ficha da OS só estaria em outra num cadastro trocado antes da trava da unidade.
 */
@Service
class AverageMaterialCosts(private val prices: PurchasePrices, private val itemCosts: ItemCostService) : MaterialCosts {
    override fun average(group: GroupId, plant: PlantId, materials: Set<UUID>): Map<UUID, UnitCost> {
        val purchased = prices.unitCosts(group, plant, PriceMethod.AVERAGE, materials).mapValues { it.value.cost.amount }
        val calculated = itemCosts.calculated(group, plant, PriceMethod.AVERAGE, materials)
        return CostRollup.priced(purchased, calculated).mapValues { UnitCost.of(it.value) }
    }
}

/**
 * Regras de custo que a Produção consulta na conferência e no encerramento. Depende só do próprio repositório,
 * de modo que Produção pode chamá-la sem formar ciclo com [InternalCostService], que lê as OS.
 */
@Service
class InternalCostLedger(private val costs: InternalCostRepository, private val stock: InternalProductionStock) : InternalCostGate {
    override fun requireEstimate(plant: PlantId, order: UUID) {
        InternalCost.beforeReceipt(costs.find(plant, order))
    }

    override fun hasEstimate(plant: PlantId, order: UUID): Boolean = costs.find(plant, order) != null

    /** O custo real integral vem da conferência de Custos; a unidade usa somente o volume aproveitável. */
    override fun finalize(plant: PlantId, order: UUID, total: Money) {
        val current = InternalCost.beforeClosing(costs.find(plant, order))
        if (current.finalizes(total, stock.consumptions(plant, order).isNotEmpty())) costs.finalize(plant, order, total.amount)
    }

    override fun finalTotal(plant: PlantId, order: UUID): Money? = costs.find(plant, order)?.total
}

/** Custo das OS de intermediário: estimativa antes da conferência e valorização dos lotes recebidos. */
@Service
class InternalCostService(
    private val authorizer: Authorizer,
    private val costs: InternalCostRepository,
    private val stock: InternalProductionStock,
    private val orders: ProductionOrders,
    private val audit: CorrectionAudit,
    private val events: ApplicationEventPublisher,
    private val itemCosts: ItemCostService,
) {
    /**
     * Conta sem política gerenciada precisa de Custos; com política, precisa abrir as OS na fábrica inteira e ver o custo delas.
     * Devolve o grupo da fábrica, que a sugestão da estimativa lê.
     */
    fun requireReader(actor: Actor, plant: PlantId): GroupId {
        if (!authorizer.managed(actor, plant)) return authorizer.require(actor, Permission.COSTS_OPEN, plant).group
        val scope = authorizer.unitScope(actor, Permission.ORDERS_OPEN, plant)
        return scope.group.takeIf { scope.allowsField(Permission.ORDERS_COSTS) } ?: forbidden()
    }

    /** Sem estimativa e com a OS aberta, sugere o custo calculado do material produzido, se ele for produto intermediário com ficha. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun read(group: GroupId, plant: PlantId, order: UUID): InternalValuation {
        val view = orders.get(plant, order)
        val output = view.output ?: notFound("A OS não abastece um intermediário")
        val valuation = value(plant, order)
        if (!InternalCost.wantsSuggestion(valuation, view.closedAt)) return valuation
        val cost = itemCosts.calculated(group, plant, PriceMethod.AVERAGE, setOf(output.materialId)).singleOrNull()
        return valuation.copy(suggestion = InternalCost.suggestion(cost))
    }

    /** Fixa a origem e o custo unitário do ensaio sob o bloqueio da OS. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun estimate(plant: PlantId, id: UUID, input: InternalEstimate, actor: Actor): InternalValuation {
        val order = orders.lock(plant, id)
        requireInternal(order)
        val (unitCost, source) = InternalCost.estimate(input)
        val existing = costs.find(plant, id)
        if (existing != null) {
            existing.requireSameEstimate(unitCost, source)
        } else {
            InternalCost.requireOpen(order.closedAt)
            costs.insert(plant, id, unitCost, source, actor)
            events.publishEvent(InternalCostEstimated(plant, id))
        }
        return value(plant, id)
    }

    /**
     * Corrige uma estimativa digitada errada enquanto a OS está aberta; a auditoria guarda a OS pelo número, o valor anterior,
     * o novo e o motivo (Dia na fábrica, A1-46).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun correctEstimate(plant: PlantId, id: UUID, input: InternalEstimate, reason: Reason, actor: Actor): InternalValuation {
        val order = orders.lock(plant, id)
        requireInternal(order)
        InternalCost.requireOpen(order.closedAt)
        val existing = InternalCost.beforeCorrection(costs.find(plant, id))
        val (unitCost, source) = InternalCost.estimate(input)
        if (existing.hasEstimate(unitCost, source)) return value(plant, id)
        costs.correctEstimate(plant, id, unitCost, source)
        val change = "${existing.estimate.plain()}->${unitCost.plain()}"
        audit.record(actor, Correction.INTERNAL_ESTIMATE, "$plant/$id/OS ${order.number}/$change", reason)
        events.publishEvent(InternalCostEstimated(plant, id))
        return value(plant, id)
    }

    private fun value(plant: PlantId, order: UUID): InternalValuation {
        val receipts = stock.receipts(plant, order)
        val consumptions = stock.consumptions(plant, order)
        val numbers = orders.numbers(plant, consumptions.map { it.orderId }.toSet())
        val uses = consumptions.map {
            val number = checkNotNull(numbers[it.orderId]) { "OS do consumo fora da unidade: ${it.orderId}" }
            LotUse(it.orderId, number, it.reportId, it.movementId, it.quantity)
        }
        return InternalCost.value(costs.find(plant, order), receipts.sumOf { it.quantity }, receipts.sumOf { it.lost }, uses)
    }

    private fun requireInternal(order: OrderView) {
        if (order.output == null) notFound("A OS não abastece um intermediário")
    }
}
