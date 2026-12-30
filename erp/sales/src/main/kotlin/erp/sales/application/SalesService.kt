package erp.sales.application

import erp.access.api.AuditedOperation
import erp.access.api.Correction
import erp.access.api.CorrectionAudit
import erp.access.api.OperationAudit
import erp.access.api.Permission
import erp.access.api.RecordScope
import erp.access.api.auditSegment
import erp.costs.api.ActiveSalesChannel
import erp.costs.api.SalesChannelDirectory
import erp.engineering.api.CatalogLookup
import erp.sales.api.KitStockCorrected
import erp.sales.api.KitStockOpened
import erp.sales.api.SaleCancelled
import erp.sales.api.SaleConfirmed
import erp.sales.api.SaleDispatched
import erp.sales.api.SaleInspectionReversed
import erp.sales.api.SaleReturned
import erp.sales.domain.Inspection
import erp.sales.domain.InspectionReversal
import erp.sales.domain.ReturnKind
import erp.sales.domain.ReturnRecord
import erp.sales.domain.Sale
import erp.sales.domain.SaleDispatch
import erp.sales.domain.StoredReversal
import erp.sales.domain.inspection
import erp.sales.domain.requireSameDispatch
import erp.sales.domain.shipment
import erp.shared.kernel.Actor
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import erp.shared.kernel.Search
import erp.shared.kernel.Text
import erp.shared.kernel.notFound
import erp.stock.api.FinishedStock
import erp.stock.api.KitBalance
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Busca do histórico: [text] no canal ou na data (aaaa-mm-dd ou dd/mm/aaaa), ou um dos [products] cujo nome tem o texto. */
data class SaleSearch(val text: String, val products: Set<UUID>)

interface SaleRepository {
    /** Vendas da mais recente para a mais antiga. Com [search], só as do canal, da data ou dos [products] buscados. */
    fun page(plant: PlantId, search: SaleSearch?, cursor: String?): Page<Sale>

    /** O nome de quem registrou cada venda dos [ids]; a sem conta conhecida fica fora. */
    fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String>

    fun find(plant: PlantId, id: UUID, lock: Boolean = false): Sale?

    fun cancelledOn(plant: PlantId, id: UUID): LocalDate?

    fun insert(plant: PlantId, sale: Sale, actor: Actor)

    fun addShipped(plant: PlantId, id: UUID, kits: Int)

    fun cancel(plant: PlantId, id: UUID, on: LocalDate, actor: Actor)

    fun dispatches(plant: PlantId, id: UUID): List<SaleDispatch>

    fun insertDispatch(plant: PlantId, sale: UUID, id: UUID, on: LocalDate, kits: Int, actor: Actor)

    fun returnEvent(plant: PlantId, sale: UUID, dispatch: UUID, kind: ReturnKind, id: UUID): ReturnRecord?

    fun insertReturn(plant: PlantId, sale: UUID, dispatch: UUID, id: UUID, record: ReturnRecord, actor: Actor)

    fun reversal(plant: PlantId, sale: UUID, dispatch: UUID, inspection: UUID): StoredReversal?

    /** Falso, sem gravar, quando o inspecionado da venda não cobre a inspeção. */
    fun insertReversal(
        plant: PlantId,
        sale: UUID,
        dispatch: UUID,
        inspection: Inspection,
        key: UUID,
        reversal: InspectionReversal,
        actor: Actor,
    ): Boolean
}

/** Taxas do canal para o produto: percentuais em pontos-base e taxa fixa em centavos; nulo é taxa não configurada. */
data class SaleChannelRates(val commission: BasisPoints?, val fixed: Long?, val payment: BasisPoints?, val tax: BasisPoints?)

/** Canal habilitado com o preço sugerido (referência do canal ou preço base) e as taxas, nulos quando ocultos. */
data class SaleChannelTerms(val id: String, val name: String, val price: Money?, val rates: SaleChannelRates?)

data class ProductChannelTerms(val productId: UUID, val channels: List<SaleChannelTerms>)

data class ProductBalance(val productId: UUID, val name: String, val balance: KitBalance)

/** Vendas de kits acabados. A reserva existe da confirmação até a expedição ou o cancelamento. */
@Service
class SalesService(
    private val sales: SaleRepository,
    private val catalog: CatalogLookup,
    private val stock: FinishedStock,
    private val channels: SalesChannelDirectory,
    private val audit: CorrectionAudit,
    private val operations: OperationAudit,
    private val events: ApplicationEventPublisher,
) {
    /** Sem o campo de preços de Vendas, o histórico segue sem os preços; sem o de nomes, sem quem registrou. */
    fun history(group: GroupId, plant: PlantId, scope: RecordScope, text: String?, cursor: String?): Page<Sale> {
        val search = Search.of(text)?.let { needle ->
            val key = Text.key(needle)
            SaleSearch(needle, catalog.products(group).filter { Text.key(it.name).contains(key) }.map { it.id }.toSet())
        }
        return sales.page(plant, search, cursor).map { projected(plant, scope, it) }
    }

    /**
     * Condições de venda de cada produto nos canais habilitados, lidas de uma vez, para o registro já sugerir preço e taxas.
     * Pelo [scope]: sem preços de Vendas não há preço; sem margem, não há taxas.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun terms(group: GroupId, plant: PlantId, scope: RecordScope): List<ProductChannelTerms> {
        val prices = scope.shows(Permission.SALES_PRICES)
        val margin = scope.shows(Permission.SALES_MARGIN)
        return channels.terms(plant, catalog.products(group).map { it.id }).map { (product, terms) ->
            ProductChannelTerms(
                product,
                terms.map {
                    SaleChannelTerms(
                        it.id,
                        it.name,
                        it.price?.takeIf { prices },
                        SaleChannelRates(it.commission, it.fixed?.cents, it.payment, it.tax).takeIf { margin },
                    )
                },
            )
        }
    }

    @Transactional(readOnly = true)
    fun channels(plant: PlantId): List<ActiveSalesChannel> = channels.active(plant)

    /** Uma venda, para o detalhe aberto por link mesmo fora da página consultada. */
    fun sale(plant: PlantId, scope: RecordScope, id: UUID): Sale =
        projected(plant, scope, listOf(sales.find(plant, id) ?: notFound("Venda não encontrada"))).single()

    /** Pelo [scope], as vendas com ou sem os preços e com ou sem o nome de quem registrou cada uma (achado 18 do manual). */
    private fun projected(plant: PlantId, scope: RecordScope, page: List<Sale>): List<Sale> {
        val prices = scope.shows(Permission.SALES_PRICES)
        val authors = if (scope.shows(Permission.SALES_PEOPLE)) sales.authors(plant, page.map { it.id }) else emptyMap()
        return page.map { sale -> (if (prices) sale else sale.withoutPrices()).copy(actorName = authors[sale.id]) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun products(group: GroupId, plant: PlantId): List<ProductBalance> {
        val products = catalog.products(group)
        val balances = stock.balances(plant, products.map { it.id })
        return products.map { ProductBalance(it.id, it.name, balances.getValue(it.id)) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun open(group: GroupId, plant: PlantId, product: UUID, request: UUID, kits: Int, actor: Actor): KitBalance {
        catalog.product(group, product)
        if (stock.open(plant, product, request, kits, actor)) events.publishEvent(KitStockOpened(plant, product, kits))
        return stock.balance(plant, product)
    }

    /** Corrige um inventário inicial digitado errado; a auditoria guarda o valor anterior e o motivo. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun correctOpening(group: GroupId, plant: PlantId, product: UUID, kits: Int, reason: Reason, actor: Actor): KitBalance {
        val name = catalog.product(group, product).name
        val before = stock.correctOpening(plant, product, kits)
        // Corrigir para o mesmo valor não muda o saldo: sem auditoria e sem fato.
        if (before != kits.toLong()) {
            // O histórico de acessos não lê o catálogo: o alvo leva o nome do produto; o id fica para a consulta.
            audit.record(actor, Correction.KIT_OPENING, "$plant/$product/${auditSegment(name)}/$before->$kits", reason)
            events.publishEvent(KitStockCorrected(plant, product, before, kits.toLong()))
        }
        return stock.balance(plant, product)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun sell(group: GroupId, plant: PlantId, request: Sale, actor: Actor): Sale {
        catalog.product(group, request.productId)
        stock.lock(plant, listOf(request.productId))
        val previous = sales.find(plant, request.id)
        val sale = request.ofChannel(previous, { channels.activeName(plant, it) }) {
            channels.referencePrice(plant, request.productId, it)
        }
        previous?.let {
            it.requireSameAs(sale)
            return it
        }
        stock.reserveSale(plant, sale.productId, sale.quantity)
        sales.insert(plant, sale, actor)
        events.publishEvent(SaleConfirmed(plant, sale.id, sale.productId, sale.quantity))
        return sale
    }

    fun dispatches(plant: PlantId, id: UUID): List<SaleDispatch> {
        sale(plant, id)
        return sales.dispatches(plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun dispatch(plant: PlantId, id: UUID, event: UUID, on: LocalDate, kits: Int, actor: Actor): Sale {
        val sale = sale(plant, id, lock = true)
        sales.dispatches(plant, id).find { it.id == event }?.let {
            requireSameDispatch(it, on, kits)
            return sale
        }
        sale.requireDispatchable(on, kits)
        stock.dispatchSale(plant, sale.productId, kits)
        sales.insertDispatch(plant, id, event, on, kits, actor)
        sales.addShipped(plant, id, kits)
        events.publishEvent(SaleDispatched(plant, id, kits))
        return sale(plant, id)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(group: GroupId, plant: PlantId, id: UUID, on: LocalDate, actor: Actor): Sale {
        val sale = sale(plant, id, lock = true)
        if (!sale.cancels(on, sales.cancelledOn(plant, id))) return sale
        stock.cancelSale(plant, sale.productId, sale.quantity)
        sales.cancel(plant, id, on, actor)
        // O histórico de acessos não lê o catálogo: o alvo leva o produto e o canal (dia na fábrica, R1-10).
        val target = "$plant/$id/${auditSegment(catalog.product(group, sale.productId).name)}/${auditSegment(sale.channel)}"
        operations.record(actor, AuditedOperation.SALE_CANCEL, target, "${sale.quantity} unidades em $on")
        events.publishEvent(SaleCancelled(plant, id))
        return sale(plant, id)
    }

    /** Ajustes não movimentam estoque; inspeções devolvem ao estoque somente os kits bons. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun recordReturn(plant: PlantId, id: UUID, dispatch: UUID, event: UUID, record: ReturnRecord, actor: Actor): Sale {
        val sale = sale(plant, id, lock = true)
        val shipment = sales.dispatches(plant, id).shipment(dispatch)
        if (!record.accepts(shipment, sales.returnEvent(plant, id, dispatch, record.kind, event))) return sale
        sales.insertReturn(plant, id, dispatch, event, record, actor)
        if (record.kind == ReturnKind.INSPECTION) {
            stock.inspectReturn(plant, sale.productId, record.good)
            events.publishEvent(SaleReturned(plant, id, record.quantity))
        } else {
            events.publishEvent(SaleAdjusted(plant, id, record.quantity))
        }
        return sale(plant, id)
    }

    /**
     * Estorna a inspeção lançada errada (Dia na fábrica, A1-36): os kits aproveitáveis dela saem do estoque de acabados e a
     * remessa volta a aceitar inspeção. A trava da venda serializa os estornos; a da conta de acabados, o disponível lido.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reverseInspection(
        plant: PlantId,
        id: UUID,
        dispatch: UUID,
        inspection: UUID,
        event: UUID,
        reversal: InspectionReversal,
        actor: Actor,
    ): Sale {
        val sale = sale(plant, id, lock = true)
        val inspected = sales.dispatches(plant, id).shipment(dispatch).inspections.inspection(inspection)
        stock.lock(plant, listOf(sale.productId))
        val available = stock.balance(plant, sale.productId).available
        if (!reversal.reverses(inspected, event, sales.reversal(plant, id, dispatch, inspection), available)) return sale
        InspectionReversal.recorded(sales.insertReversal(plant, id, dispatch, inspected, event, reversal, actor))
        if (inspected.good > 0) stock.reverseInspection(plant, sale.productId, inspected.good)
        events.publishEvent(SaleInspectionReversed(plant, id, inspected.good + inspected.damaged))
        return sale(plant, id)
    }

    private fun sale(plant: PlantId, id: UUID, lock: Boolean = false) =
        sales.find(plant, id, lock) ?: notFound("Venda ausente nesta fábrica")
}
