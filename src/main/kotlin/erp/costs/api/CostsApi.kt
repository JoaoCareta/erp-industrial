package erp.costs.api

import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.math.BigDecimal
import java.util.UUID

/** Canal habilitado na fábrica, oferecido no registro de vendas. */
data class ActiveSalesChannel(val id: String, val name: String)

/** Canais de venda configurados em Custos, para o registro de vendas. */
interface SalesChannelDirectory {
    fun active(plant: PlantId): List<ActiveSalesChannel>

    /**
     * Nome vigente do canal, que a venda guarda como retrato histórico. Bloqueia a linha do canal até o fim da transação
     * da confirmação; um canal desabilitado é recusado e um identificador desconhecido falha com "Canal não encontrado".
     */
    fun activeName(plant: PlantId, channelId: String): String

    /** Preço de referência gravado em Custos para o produto no canal, em reais; nulo sem referência (auditoria 1.7). */
    fun referencePrice(plant: PlantId, product: UUID, channelId: String): BigDecimal?
}

/** As taxas ou a situação de um canal de venda mudaram. */
data class ChannelChanged(override val plant: PlantId, val channelId: String) : PlantEvent

/** O anúncio de um produto num canal mudou. */
data class ListingChanged(override val plant: PlantId, val productId: UUID, val channelId: String) : PlantEvent

/** A OS de intermediário recebeu a estimativa de custo unitário. */
data class InternalCostEstimated(override val plant: PlantId, val orderId: UUID) : PlantEvent
