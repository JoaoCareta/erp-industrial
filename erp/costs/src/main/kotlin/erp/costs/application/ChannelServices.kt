package erp.costs.application

import erp.access.api.AuditedOperation
import erp.access.api.OperationAudit
import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.costs.api.ActiveSalesChannel
import erp.costs.api.BasePriceChanged
import erp.costs.api.ChannelChanged
import erp.costs.api.ListingChanged
import erp.costs.api.SaleTerms
import erp.costs.api.SalesChannelDirectory
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.ListingChange
import erp.costs.domain.MAX_CENTS
import erp.costs.domain.SalesChannels
import erp.engineering.api.CatalogLookup
import erp.production.api.BoardAmount
import erp.production.api.BoardFinances
import erp.production.api.ProtectedField
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.Shown
import erp.shared.kernel.ensure
import erp.shared.kernel.notFound
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

/** Condições de um canal habilitado para um produto: referência em centavos e comissão em pontos-base. */
data class ChannelTerms(val product: UUID, val channel: String, val referenceCents: BigDecimal?, val commissionBp: BigDecimal?)

interface SalesChannelRepository {
    /** Canais gravados pela fábrica, por nome; com [product], traz a referência e a taxa fixa daquele produto. */
    fun stored(plant: PlantId, product: UUID?): List<ChannelSettings>

    /** Nome e habilitação do canal gravado, bloqueando a linha até o fim da transação. */
    fun lockState(plant: PlantId, channelId: String): Pair<String, Boolean>?

    fun store(plant: PlantId, channel: ChannelSettings)

    fun storeListing(group: GroupId, plant: PlantId, product: UUID, channel: ChannelSettings)

    /** Preço base de venda do produto na fábrica, em centavos; nulo sem preço base. */
    fun basePrice(plant: PlantId, product: UUID): Long?

    /** Preço base, em centavos, de cada um dos [products] que tem preço base. */
    fun basePrices(plant: PlantId, products: Collection<UUID>): Map<UUID, Long>

    /** Os canais com valores gravados para cada um dos [products], como [stored] os traz para um produto. */
    fun listed(plant: PlantId, products: Collection<UUID>): Map<UUID, List<ChannelSettings>>

    /** Grava o preço base; nulo apaga. */
    fun storeBasePrice(group: GroupId, plant: PlantId, product: UUID, cents: Long?)

    /** Condições dos canais habilitados com valores gravados para os produtos, por nome do canal. */
    fun activeTerms(plant: PlantId, products: Collection<UUID>): List<ChannelTerms>
}

private fun missingChannel(): Nothing = notFound("Canal não encontrado")

/** Canais de venda da fábrica e os preços de referência por produto. */
@Service
class SalesChannelService(
    private val channels: SalesChannelRepository,
    private val catalog: CatalogLookup,
    private val plants: PlantLock,
    private val audit: OperationAudit,
    private val events: ApplicationEventPublisher,
) : SalesChannelDirectory {
    fun list(plant: PlantId, product: UUID? = null): List<ChannelSettings> = SalesChannels.merge(channels.stored(plant, product))

    /** Canais projetados pelos campos de Custos visíveis no [scope]; com [product], confere que ele é um produto do grupo. */
    fun read(scope: RecordScope, plant: PlantId, product: UUID?): List<ChannelSettings> {
        if (product != null) catalog.product(scope.group, product)
        val fields = CostFields.of(scope)
        return list(plant, product).map { it.visibleTo(fields) }
    }

    override fun active(plant: PlantId): List<ActiveSalesChannel> = list(plant).filter {
        it.active
    }.map { ActiveSalesChannel(it.id, it.name) }

    override fun activeName(plant: PlantId, channelId: String): String {
        val (name, active) = channels.lockState(plant, channelId)
            ?: SalesChannels.DEFAULTS[channelId]?.let { it to false }
            ?: missingChannel()
        ensure(active) { "Canal de venda desabilitado" }
        return name
    }

    /** A referência do canal prevalece; sem ela, vale o preço base do produto. */
    override fun referencePrice(plant: PlantId, product: UUID, channelId: String): BigDecimal? =
        (channels.stored(plant, product).find { it.id == channelId }?.ref ?: channels.basePrice(plant, product))
            ?.let { Money.ofCents(it).amount }

    /** Canais habilitados com o preço sugerido (referência do canal ou preço base) e as taxas que valem para o produto. */
    override fun terms(plant: PlantId, products: Collection<UUID>): Map<UUID, List<SaleTerms>> {
        if (products.isEmpty()) return emptyMap()
        val plantChannels = channels.stored(plant, null)
        val listed = channels.listed(plant, products)
        val bases = channels.basePrices(plant, products)
        return products.associateWith { product ->
            SalesChannels.merge(SalesChannels.listing(plantChannels, listed[product].orEmpty())).filter { it.active }.map {
                it.terms(bases[product])
            }
        }
    }

    fun basePrice(group: GroupId, plant: PlantId, product: UUID): Long? {
        catalog.product(group, product)
        return channels.basePrice(plant, product)
    }

    /** Como [change]: o bloqueio da fábrica vem antes de comparar com o preço gravado. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun changeBasePrice(group: GroupId, plant: PlantId, product: UUID, cents: Long?, actor: Actor): Long? {
        catalog.product(group, product)
        ensure(cents == null || cents in 1..MAX_CENTS) { "Informe um preço base positivo com até duas casas decimais" }
        plants.lock(plant)
        if (channels.basePrice(plant, product) == cents) return cents
        channels.storeBasePrice(group, plant, product, cents)
        audit.record(actor, AuditedOperation.BASE_PRICE_CHANGE, "$plant/$product", cents.toString())
        events.publishEvent(BasePriceChanged(plant, product))
        return cents
    }

    /**
     * O bloqueio da fábrica serializa as alterações, inclusive o primeiro uso de um canal inicial ainda sem linha gravada.
     * Sem mudança, devolve o canal sem gravar, auditar nem publicar (ADR 0010), como [changeBasePrice] e [listing].
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun change(plant: PlantId, id: String, change: ChannelChange, actor: Actor): ChannelSettings {
        SalesChannels.requireValidId(id)
        plants.lock(plant)
        val current = list(plant)
        val updated = SalesChannels.change(id, current, change)
        if (updated == current.find { it.id == id }) return updated
        channels.store(plant, updated)
        audit.record(actor, AuditedOperation.CHANNEL_CHANGE, "$plant/$id", change.toString())
        events.publishEvent(ChannelChanged(plant, id))
        return updated
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun listing(group: GroupId, plant: PlantId, product: UUID, channelId: String, change: ListingChange, actor: Actor): ChannelSettings {
        catalog.product(group, product)
        plants.lock(plant)
        val channel = list(plant, product).find { it.id == channelId } ?: missingChannel()
        val updated = channel.withListing(change)
        if (updated == channel) return updated
        // O canal inicial ainda sem linha gravada ganha a sua antes da condição do produto, que a referencia.
        channels.store(plant, channel)
        channels.storeListing(group, plant, product, updated)
        audit.record(actor, AuditedOperation.LISTING_CHANGE, "$plant/$product/$channelId", change.toString())
        events.publishEvent(ListingChanged(plant, product, channelId))
        return updated
    }
}

/** Valores financeiros dos cartões do quadro de produção. Depende só dos repositórios de Custos, sem ciclo de beans com Produção. */
@Service
class BoardFinanceQuery(private val costs: InternalCostRepository, private val channels: SalesChannelRepository) : BoardFinances {
    override fun values(plant: PlantId, orders: Map<UUID, UUID>): Map<UUID, List<BoardAmount>> {
        val amounts = mutableMapOf<UUID, MutableList<BoardAmount>>()
        fun add(id: UUID, amount: BoardAmount) = amounts.getOrPut(id) { mutableListOf() }.add(amount)
        for ((id, value) in costs.estimates(plant, orders.keys)) {
            add(id, BoardAmount(ProtectedField.COSTS, "Custo unitário estimado", Shown.Reais(Money.of(value))))
        }
        val ordersByProduct = orders.entries.groupBy({ it.value }, { it.key })
        for (terms in channels.activeTerms(plant, ordersByProduct.keys)) {
            for (id in ordersByProduct.getValue(terms.product)) {
                terms.referenceCents?.let {
                    add(
                        id,
                        BoardAmount(
                            ProtectedField.PRICES,
                            "Preço de referência · " + terms.channel,
                            Shown.Reais(Money.of(it.movePointLeft(2))),
                        ),
                    )
                }
                terms.commissionBp?.let {
                    add(id, BoardAmount(ProtectedField.MARGIN, "Comissão · " + terms.channel, Shown.Percent(it.movePointLeft(2))))
                }
            }
        }
        return amounts
    }
}
