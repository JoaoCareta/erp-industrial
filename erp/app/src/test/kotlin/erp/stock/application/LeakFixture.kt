package erp.stock.application

import erp.costs.domain.StageRates

/** Exemplo ruim do `HarnessSelfTest`: o estoque usa o domínio de custos sem passar pela `api`. */
class LeakFixture {
    fun rates() = StageRates
}
