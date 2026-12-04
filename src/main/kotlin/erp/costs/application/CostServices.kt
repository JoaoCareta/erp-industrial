package erp.costs.application

import erp.access.api.AuditedOperation
import erp.access.api.Correction
import erp.access.api.CorrectionAudit
import erp.access.api.OperationAudit
import erp.costs.api.InternalCostEstimated
import erp.costs.domain.CostFields
import erp.costs.domain.CostSimulation
import erp.costs.domain.Estimate
import erp.costs.domain.InternalCost
import erp.costs.domain.InternalEstimate
import erp.costs.domain.InternalValuation
import erp.costs.domain.LotUse
import erp.costs.domain.MaterialPrices
import erp.costs.domain.Quote
import erp.costs.domain.RoutedMaterial
import erp.costs.domain.SimulationMaterial
import erp.costs.domain.StageRates
import erp.engineering.api.ProductionCatalog
import erp.engineering.api.PublishedProduct
import erp.production.api.InternalCostGate
import erp.production.api.OrderView
import erp.production.api.ProductionOrders
import erp.purchasing.api.PriceMethod
import erp.purchasing.api.PurchasePrices
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.Quantity
import erp.shared.kernel.Reason
import erp.shared.kernel.conflict
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict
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

    fun materialPrices(plant: PlantId): Map<UUID, BigDecimal>

    /** Grava ou substitui o preço de cada material informado; os demais continuam como estão. */
    fun storeMaterialPrices(plant: PlantId, prices: Map<UUID, BigDecimal>)
}

/** Simulação de preço de um kit a partir da ficha publicada e das compras da fábrica. */
@Service
class CostingService(
    private val sheets: ProductionCatalog,
    private val prices: PurchasePrices,
    private val rates: StageRateRepository,
    private val audit: OperationAudit,
) {
    fun products(group: GroupId): List<PublishedProduct> = sheets.products(group)

    fun stages(group: GroupId, product: UUID, version: Int): List<String> = sheets.sheet(group, product, version).pieces.flatMap {
        it.steps
    }.distinct()

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun simulate(group: GroupId, plant: PlantId, product: UUID, version: Int, input: Estimate, visible: CostFields): Quote {
        val sheet = sheets.sheet(group, product, version)
        val steps = sheet.pieces.flatMap { it.steps }.distinct()
        val materials = sheet.materials.map { RoutedMaterial(it.materialId, it.name, it.unitCode, Quantity.of(it.perKit)) }
        val method = keyed<PriceMethod>(input.method)
        // Sem custos visíveis a simulação não lê as compras: nenhum valor derivado delas chega à resposta.
        val unitCosts = method?.takeIf { visible.costs }?.let { prices.unitCosts(plant, it) }.orEmpty()
        // O preço digitado na tela vale mais que a compra: a simulação é o custo que a fábrica quer estudar.
        return CostSimulation.quote(
            materials,
            steps,
            sheet.stageMinutes,
            input,
            unitCosts + MaterialPrices.validate(input.materials),
            visible,
        )
    }

    /** Materiais da ficha com o preço gravado; quem não vê custos recebe a lista sem preços. */
    fun materials(group: GroupId, plant: PlantId, product: UUID, version: Int, showPrices: Boolean): List<SimulationMaterial> {
        val stored = if (showPrices) rates.materialPrices(plant) else emptyMap()
        return sheets.sheet(group, product, version).materials.map {
            SimulationMaterial(it.materialId, it.name, it.unitCode, it.perKit.toPlainString(), stored[it.materialId]?.toPlainString())
        }
    }

    /** Como as taxas: só grava e audita os preços que mudaram. */
    @Transactional
    fun saveMaterialPrices(plant: PlantId, input: Map<String, String>, actor: Actor) {
        ensure(input.isNotEmpty()) { "Informe o preço de ao menos um material" }
        val stored = rates.materialPrices(plant)
        val changed = MaterialPrices.validate(input).filter { (material, price) -> stored[material] != price }
        if (changed.isEmpty()) return
        rates.storeMaterialPrices(plant, changed)
        audit.record(actor, AuditedOperation.MATERIAL_PRICE_CHANGE, plant.value, changed.toString())
    }

    fun rates(plant: PlantId): Map<String, String> = rates.stored(plant).mapValues { it.value.toPlainString() }

    /** Só grava e audita as taxas que mudaram: calcular de novo com os mesmos valores não deixa rastro. */
    @Transactional
    fun saveRates(plant: PlantId, input: Map<String, String>, actor: Actor) {
        val stored = rates.stored(plant)
        val changed = StageRates.validate(input).filter { (stage, rate) -> stored[stage] != rate }
        if (changed.isEmpty()) return
        rates.store(plant, changed)
        audit.record(actor, AuditedOperation.STAGE_RATE_CHANGE, plant.value, changed.toString())
    }
}

/**
 * Regras de custo que a Produção consulta na conferência e no encerramento. Depende só do próprio repositório,
 * de modo que Produção pode chamá-la sem formar ciclo com [InternalCostService], que lê as OS.
 */
@Service
class InternalCostLedger(private val costs: InternalCostRepository, private val stock: InternalProductionStock) : InternalCostGate {
    override fun requireEstimate(plant: PlantId, order: UUID) {
        if (costs.find(plant, order) == null) conflict("Registre a estimativa de custo e sua origem antes da conferência")
    }

    /** O custo real integral vem da conferência de Custos; a unidade usa somente o volume aproveitável. */
    override fun finalize(plant: PlantId, order: UUID, total: String?) {
        val amount = InternalCost.total(total)
        val current = costs.find(plant, order) ?: conflict("Registre a estimativa antes de encerrar esta OS")
        if (current.finalizes(amount, stock.consumptions(plant, order).isNotEmpty())) costs.finalize(plant, order, amount.amount)
    }
}

/** Custo das OS de intermediário: estimativa antes da conferência e valorização dos lotes recebidos. */
@Service
class InternalCostService(
    private val costs: InternalCostRepository,
    private val stock: InternalProductionStock,
    private val orders: ProductionOrders,
    private val audit: CorrectionAudit,
    private val events: ApplicationEventPublisher,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun read(plant: PlantId, order: UUID): InternalValuation {
        requireInternal(orders.get(plant, order))
        return value(plant, order)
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
            ensureNoConflict(order.closedAt == null) { "A OS está encerrada" }
            costs.insert(plant, id, unitCost, source, actor)
            events.publishEvent(InternalCostEstimated(plant, id))
        }
        return value(plant, id)
    }

    /** Corrige uma estimativa digitada errada enquanto a OS está aberta; a auditoria guarda o valor anterior e o motivo. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun correctEstimate(plant: PlantId, id: UUID, input: InternalEstimate, reason: Reason, actor: Actor): InternalValuation {
        val order = orders.lock(plant, id)
        requireInternal(order)
        ensureNoConflict(order.closedAt == null) { "A OS está encerrada" }
        val existing = costs.find(plant, id) ?: conflict("Registre a estimativa antes de corrigi-la")
        val (unitCost, source) = InternalCost.estimate(input)
        costs.correctEstimate(plant, id, unitCost, source)
        audit.record(actor, Correction.INTERNAL_ESTIMATE, "$plant/$id/${existing.estimate.plain()}->${unitCost.plain()}", reason)
        events.publishEvent(InternalCostEstimated(plant, id))
        return value(plant, id)
    }

    private fun value(plant: PlantId, order: UUID): InternalValuation {
        val receipts = stock.receipts(plant, order)
        val uses = stock.consumptions(plant, order).map { LotUse(it.orderId, it.reportId, it.movementId, Quantity.of(it.quantity)) }
        return InternalCost.value(costs.find(plant, order), receipts.sumOf { it.quantity }, receipts.sumOf { it.lost }, uses)
    }

    private fun requireInternal(order: OrderView) {
        if (order.output == null) notFound("A OS não abastece um intermediário")
    }
}
