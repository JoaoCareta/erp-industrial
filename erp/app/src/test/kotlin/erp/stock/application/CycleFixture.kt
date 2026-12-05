package erp.stock.application

import erp.costs.api.CycleBackFixture

/** Exemplo ruim do `HarnessSelfTest`: metade de um ciclo entre estoque e custos. */
class CycleFixture(val back: CycleBackFixture?)
