package erp.costs.application

import erp.costs.api.ContractFixture
import erp.costs.api.ProvidedFixture

/** Exemplo do `HarnessSelfTest`: o uso do contrato pelo próprio contexto, que não conta. */
class OwnUseFixture(private val contract: ContractFixture, private val needed: ProvidedFixture) {
    fun use() = contract.idle() + needed.provided()
}
