package erp.stock.application

import erp.costs.api.ContractFixture
import erp.costs.api.ProvidedFixture

/** Exemplo do `HarnessSelfTest`: outro contexto chama um método do contrato e implementa o que o dono pede. */
class ContractUseFixture(private val contract: ContractFixture) : ProvidedFixture {
    override fun provided() = contract.total()
}
