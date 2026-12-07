package erp.costs.api

import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Money
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.math.BigDecimal
import java.util.UUID

/** Canal habilitado na fábrica, oferecido no registro de vendas. */
data class ActiveSalesChannel(val id: String, val name: String)

/**
 * Condições para vender um produto num canal habilitado: preço sugerido (referência do canal ou, sem ela, preço base do
 * produto), taxa fixa e taxas percentuais vigentes.
 */
data class SaleTerms(
    val id: String,
    val name: String,
    val price: Money?,
    val commission: BasisPoints?,
    val fixed: Money?,
    val payment: BasisPoints?,
    val tax: BasisPoints?,
)

/** Canais de venda configurados em Custos, para o registro de vendas. */
interface SalesChannelDirectory {
    fun active(plant: PlantId): List<ActiveSalesChannel>

    /**
     * Nome vigente do canal, que a venda guarda como retrato histórico. Bloqueia a linha do canal até o fim da transação
     * da confirmação; um canal desabilitado é recusado e um identificador desconhecido falha com "Canal não encontrado".
     */
    fun activeName(plant: PlantId, channelId: String): String

    /**
     * Preço de referência do produto no canal, em reais: a referência gravada no canal ou, sem ela, o preço base do produto;
     * nulo sem nenhum dos dois (auditoria 1.7).
     */
    fun referencePrice(plant: PlantId, product: UUID, channelId: String): BigDecimal?

    /** Canais habilitados com as condições de venda de cada um dos [products]; a lista é vazia sem canal habilitado. */
    fun terms(plant: PlantId, products: Collection<UUID>): Map<UUID, List<SaleTerms>>
}

/** As taxas ou a situação de um canal de venda mudaram. */
data class ChannelChanged(override val plant: PlantId, val channelId: String) : PlantEvent

/** O anúncio de um produto num canal mudou. */
data class ListingChanged(override val plant: PlantId, val productId: UUID, val channelId: String) : PlantEvent

/** O preço base de venda de um produto mudou (gravado ou apagado). */
data class BasePriceChanged(override val plant: PlantId, val productId: UUID) : PlantEvent

/** O R$/hora de etapas da fábrica mudou; [stages] traz só as etapas alteradas. */
data class StageRatesChanged(override val plant: PlantId, val stages: Set<String>) : PlantEvent

/** A OS de intermediário recebeu a estimativa de custo unitário. */
data class InternalCostEstimated(override val plant: PlantId, val orderId: UUID) : PlantEvent
