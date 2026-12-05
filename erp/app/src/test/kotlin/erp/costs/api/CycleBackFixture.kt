package erp.costs.api

import erp.stock.application.CycleFixture

/** Exemplo ruim do `HarnessSelfTest`: a outra metade do ciclo de `CycleFixture`. */
class CycleBackFixture(val there: CycleFixture?)
