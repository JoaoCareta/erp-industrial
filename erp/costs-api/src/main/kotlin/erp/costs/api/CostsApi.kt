package erp.costs.api

import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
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
     * nulo sem nenhum dos dois.
     */
    fun referencePrice(plant: PlantId, product: UUID, channelId: String): Money?

    /** Canais habilitados com as condições de venda de cada um dos [products]; a lista é vazia sem canal habilitado. */
    fun terms(plant: PlantId, products: Collection<UUID>): Map<UUID, List<SaleTerms>>
}
