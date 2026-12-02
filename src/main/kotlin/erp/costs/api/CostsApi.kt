package erp.costs.api

import erp.shared.kernel.PlantId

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
}
