package erp.costs.application

import erp.access.api.PlantLock
import erp.access.api.RecordScope
import erp.costs.api.ActiveSalesChannel
import erp.costs.api.SalesChannelDirectory
import erp.costs.domain.ChannelChange
import erp.costs.domain.ChannelSettings
import erp.costs.domain.CostFields
import erp.costs.domain.ListingChange
import erp.costs.domain.SalesChannels
import erp.engineering.api.CatalogLookup
import erp.production.api.BoardAmount
import erp.production.api.BoardFinances
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantChanged
import erp.shared.kernel.PlantId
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
    fun stored(plant: String, product: UUID?): List<ChannelSettings>

    /** Nome e habilitação do canal gravado, bloqueando a linha até o fim da transação. */
    fun lockState(plant: String, channelId: String): Pair<String, Boolean>?

    fun store(plant: String, channel: ChannelSettings)

    fun storeListing(group: GroupId, plant: String, product: UUID, channel: ChannelSettings)

    /** Condições dos canais habilitados com valores gravados para os produtos, por nome do canal. */
    fun activeTerms(plant: String, products: Collection<UUID>): List<ChannelTerms>
}

private fun missingChannel(): Nothing = notFound("Canal não encontrado")

/** Canais de venda da fábrica e os preços de referência por produto. */
@Service
class SalesChannelService(
    private val channels: SalesChannelRepository,
    private val catalog: CatalogLookup,
    private val plants: PlantLock,
    private val events: ApplicationEventPublisher,
) : SalesChannelDirectory {
    fun list(plant: String, product: UUID? = null): List<ChannelSettings> = SalesChannels.merge(channels.stored(plant, product))

    /** Canais projetados pelos campos de Custos visíveis no [scope]; com [product], confere que ele é um produto do grupo. */
    fun read(scope: RecordScope, plant: String, product: UUID?): List<ChannelSettings> {
        if (product != null) catalog.product(scope.group, product)
        val fields = CostFields.of(scope)
        return list(plant, product).map { it.visibleTo(fields) }
    }

    override fun active(plant: String): List<ActiveSalesChannel> = list(plant).filter {
        it.active
    }.map { ActiveSalesChannel(it.id, it.name) }

    override fun activeName(plant: String, channelId: String): String {
        val (name, active) = channels.lockState(plant, channelId)
            ?: SalesChannels.DEFAULTS[channelId]?.let { it to false }
            ?: missingChannel()
        ensure(active) { "Canal de venda desabilitado" }
        return name
    }

    /** O bloqueio da fábrica serializa as alterações, inclusive o primeiro uso de um canal inicial ainda sem linha gravada. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun change(plant: String, id: String, change: ChannelChange): ChannelSettings {
        SalesChannels.requireValidId(id)
        events.publishEvent(PlantChanged(PlantId(plant)))
        plants.lock(PlantId(plant))
        return SalesChannels.change(id, list(plant), change).also { channels.store(plant, it) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun listing(group: GroupId, plant: String, product: UUID, channelId: String, change: ListingChange): ChannelSettings {
        catalog.product(group, product)
        events.publishEvent(PlantChanged(PlantId(plant)))
        plants.lock(PlantId(plant))
        val channel = list(plant, product).find { it.id == channelId } ?: missingChannel()
        val updated = channel.withListing(change)
        channels.store(plant, channel)
        channels.storeListing(group, plant, product, updated)
        return updated
    }
}

/** Valores financeiros dos cartões do quadro de produção. Depende só dos repositórios de Custos, sem ciclo de beans com Produção. */
@Service
class BoardFinanceQuery(private val costs: InternalCostRepository, private val channels: SalesChannelRepository) : BoardFinances {
    override fun values(plant: String, orders: Map<UUID, UUID>): Map<UUID, List<BoardAmount>> {
        val amounts = mutableMapOf<UUID, MutableList<BoardAmount>>()
        fun add(id: UUID, amount: BoardAmount) = amounts.getOrPut(id) { mutableListOf() }.add(amount)
        for ((id, value) in costs.estimates(plant, orders.keys)) {
            add(
                id,
                BoardAmount(
                    "costs",
                    "Custo unitário estimado",
                    currency(
                        value.stripTrailingZeros().let {
                            if (it.scale() <
                                2
                            ) {
                                it.setScale(2)
                            } else {
                                it
                            }
                        },
                    ),
                ),
            )
        }
        val ordersByProduct = orders.entries.groupBy({ it.value }, { it.key })
        for (terms in channels.activeTerms(plant, ordersByProduct.keys)) {
            for (id in ordersByProduct.getValue(terms.product)) {
                terms.referenceCents?.let {
                    add(id, BoardAmount("prices", "Preço de referência · " + terms.channel, currency(it.movePointLeft(2))))
                }
                terms.commissionBp?.let {
                    val percent = it.movePointLeft(2).stripTrailingZeros().toPlainString().replace('.', ',')
                    add(id, BoardAmount("margin", "Comissão · " + terms.channel, "$percent%"))
                }
            }
        }
        return amounts
    }

    private fun currency(value: BigDecimal) = "R$ " + value.toPlainString().replace('.', ',')
}
